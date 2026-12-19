package dev.femitems.plugin.jukebox

import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Bukkit
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.block.Jukebox
import org.bukkit.entity.Player
import org.bukkit.event.Event
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.block.BlockBurnEvent
import org.bukkit.event.block.BlockExplodeEvent
import org.bukkit.event.entity.EntityExplodeEvent
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryDragEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.InventoryHolder
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.java.JavaPlugin

/**
 * Disc storage and playlists for vanilla jukeboxes and the Admin Jukebox (not the Custom Jukebox, which only
 * plays its own songs). Up to [CAPACITY] discs are stored on the block itself (`femjukebox:stored_discs`); a
 * playlist plays their songs through [MusicService] in order or shuffled, looping until stopped. The discs never
 * leave storage while they play, so a playlist can't lose or copy one.
 *
 * Threading: the storage page is only a view. Depositing takes the disc on the player's thread, then adds it on
 * the block's region thread (or gives it back if the block is gone or full); taking one out removes it on the
 * region thread first, then gives it on the player's thread. Block events already run on the region thread.
 */
class JukeboxPlaylists(
    private val plugin: JavaPlugin,
    private val music: MusicService,
    private val settings: () -> JukeboxSettings = { JukeboxSettings() },
) : Listener {

    /** Identifies a storage page; [tier] is null for a vanilla jukebox. */
    class Holder(val pos: BlockPos, val tier: JukeboxTier?, val stored: List<ItemStack>) : InventoryHolder {
        lateinit var backing: Inventory
        override fun getInventory(): Inventory = backing
    }

    /** Admin Jukebox's home page "Back" target; set by [JukeboxMenu]. */
    @Volatile
    var backToHome: (Player, BlockPos) -> Unit = { _, _ -> }

    /** Releases a disc inserted in an Admin Jukebox before a playlist starts there; set by [JukeboxMenu]. */
    @Volatile
    var releaseInserted: (Block) -> Unit = {}

    // ---------------------------------------------------------------- storage (region thread)

    /** Which jukeboxes have storage: vanilla ones and the Admin Jukebox. Null = none (not a jukebox, or a Custom Jukebox). */
    private fun storageKind(block: Block): Pair<Jukebox, JukeboxTier?>? {
        if (block.type != Material.JUKEBOX) return null
        val state = block.getState(false) as? Jukebox ?: return null
        val tier = JukeboxItems.tierOf(state)
        if (tier == JukeboxTier.PLAYER) return null
        return state to tier
    }

    private fun stored(state: Jukebox): MutableList<ItemStack> {
        val bytes = state.persistentDataContainer.get(JukeboxKeys.STORED_DISCS, PersistentDataType.BYTE_ARRAY) ?: return ArrayList()
        return try {
            ItemStack.deserializeItemsFromBytes(bytes).filterNot { it.isEmpty }.toMutableList()
        } catch (e: IllegalArgumentException) {
            plugin.logger.warning("Could not read the discs stored in a jukebox: ${e.message}")
            ArrayList()
        }
    }

    private fun save(state: Jukebox, discs: List<ItemStack>) {
        val pdc = state.persistentDataContainer
        if (discs.isEmpty()) pdc.remove(JukeboxKeys.STORED_DISCS)
        else pdc.set(JukeboxKeys.STORED_DISCS, PersistentDataType.BYTE_ARRAY, ItemStack.serializeItemsAsBytes(discs))
        state.update(true, false)
    }

    /** Whether [item] can be stored in a jukebox of [tier]: a vanilla one takes music discs; the Admin Jukebox anything it plays. */
    private fun storable(item: ItemStack?, tier: JukeboxTier?): Boolean = songFor(item, tier) != null

    private fun songFor(item: ItemStack?, tier: JukeboxTier?): Song? =
        if (tier == null) JukeboxItems.discSong(item) else JukeboxItems.trackFor(item, music.catalog)

    private fun songsOf(discs: List<ItemStack>, tier: JukeboxTier?): List<Song> = discs.mapNotNull { songFor(it, tier) }

    /** Drops every stored disc of a jukebox that is going away (broken, blown up, burnt). Region thread. */
    fun dropStored(block: Block) {
        if (block.type != Material.JUKEBOX) return
        val state = block.getState(false) as? Jukebox ?: return
        val discs = stored(state)
        if (discs.isEmpty()) return
        state.persistentDataContainer.remove(JukeboxKeys.STORED_DISCS)
        state.update(true, false)
        val pos = BlockPos.of(block)
        music.stopAt(pos)
        closeViewers(pos)
        for (disc in discs) block.world.dropItemNaturally(block.location.add(0.5, 0.5, 0.5), disc)
    }

    // ---------------------------------------------------------------- the storage page

    /** Opens the storage page of the jukebox at [pos]; call from any thread. */
    fun open(player: Player, pos: BlockPos) {
        if (!settings().discStorage) return
        onRegion(pos) { block ->
            val (state, tier) = storageKind(block) ?: return@onRegion
            val discs = stored(state)
            player.scheduler.run(plugin, { show(player, pos, tier, discs) }, null)
        }
    }

    private fun show(player: Player, pos: BlockPos, tier: JukeboxTier?, discs: List<ItemStack>) {
        val holder = Holder(pos, tier, discs)
        val name = tier?.title ?: "Jukebox"
        val inventory = Bukkit.createInventory(holder, 54, JukeboxItems.plain("$name • Playlist", NamedTextColor.LIGHT_PURPLE))
        holder.backing = inventory
        discs.take(CAPACITY).forEachIndexed { slot, disc ->
            inventory.setItem(slot, disc.clone().apply {
                editMeta { it.lore(listOf(JukeboxItems.plain(songFor(disc, tier)?.title ?: "?", NamedTextColor.WHITE),
                    JukeboxItems.plain("Click to take it out", NamedTextColor.GRAY))) }
            })
        }
        inventory.setItem(PLAY, button(Material.LIME_DYE, "Play in order", "Plays the stored discs one after another, then starts over"))
        inventory.setItem(SHUFFLE, button(Material.COMPASS, "Shuffle", "Plays the stored discs in a random order"))
        inventory.setItem(STOP, button(Material.BARRIER, "Stop"))
        inventory.setItem(BACK, button(Material.ARROW, if (tier == null) "Close" else "Back"))
        inventory.setItem(INFO, button(Material.BOOK, "Stored discs: ${discs.size}/$CAPACITY",
            "Click a disc in your inventory to store it"))
        player.openInventory(inventory)
    }

    private fun button(material: Material, name: String, lore: String? = null): ItemStack = ItemStack(material).apply {
        editMeta { meta ->
            meta.displayName(JukeboxItems.plain(name))
            if (lore != null) meta.lore(listOf(JukeboxItems.plain(lore, NamedTextColor.GRAY)))
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    fun onClick(event: InventoryClickEvent) {
        val holder = event.view.topInventory.getHolder(false) as? Holder ?: return
        event.isCancelled = true
        val player = event.whoClicked as? Player ?: return
        val pos = holder.pos
        // Switched off while the page was open: taking stored discs out still works, nothing else does.
        if (!settings().discStorage && !(event.clickedInventory == event.view.topInventory && event.slot in 0 until CAPACITY)) {
            player.closeInventory()
            return
        }
        if (event.clickedInventory == event.view.bottomInventory) {
            val item = event.currentItem ?: return
            if (!storable(item, holder.tier)) return
            // Take it now (player's thread); the block adds it, or it comes back.
            val disc = item.asOne()
            event.currentItem = item.subtract()
            deposit(player, pos, disc)
            return
        }
        if (event.clickedInventory != event.view.topInventory) return
        when (val slot = event.slot) {
            in 0 until CAPACITY -> holder.stored.getOrNull(slot)?.let { expected -> withdraw(player, pos, slot, expected) }
            PLAY -> play(player, pos, shuffle = false)
            SHUFFLE -> play(player, pos, shuffle = true)
            STOP -> {
                music.stopAt(pos)
                player.sendMessage(JukeboxMessages.stopped())
            }
            BACK -> if (holder.tier == null) player.closeInventory() else backToHome(player, pos)
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    fun onDrag(event: InventoryDragEvent) {
        if (event.view.topInventory.getHolder(false) is Holder) event.isCancelled = true
    }

    private fun deposit(player: Player, pos: BlockPos, disc: ItemStack) {
        val location = pos.location()
        if (location == null || !plugin.isEnabled) return give(player, disc)
        plugin.server.regionScheduler.execute(plugin, location) {
            val kind = storageKind(location.block)
            val discs = kind?.let { stored(it.first) }
            if (kind == null || discs == null || discs.size >= CAPACITY || !storable(disc, kind.second)) {
                player.scheduler.run(plugin, {
                    give(player, disc)
                    if (discs != null && discs.size >= CAPACITY) player.sendMessage(JukeboxMessages.storageFull(CAPACITY))
                }, null)
                return@execute
            }
            discs += disc
            save(kind.first, discs)
            music.updatePlaylist(pos, songsOf(discs, kind.second))
            player.scheduler.run(plugin, { show(player, pos, kind.second, discs) }, null)
        }
    }

    private fun withdraw(player: Player, pos: BlockPos, slot: Int, expected: ItemStack) {
        onRegion(pos) { block ->
            val (state, tier) = storageKind(block) ?: return@onRegion
            val discs = stored(state)
            // Someone else may have changed it since this page opened: only take what is really there.
            if (discs.getOrNull(slot)?.isSimilar(expected) != true) {
                player.scheduler.run(plugin, { show(player, pos, tier, discs) }, null)
                return@onRegion
            }
            val disc = discs.removeAt(slot)
            save(state, discs)
            music.updatePlaylist(pos, songsOf(discs, tier))
            player.scheduler.run(plugin, {
                give(player, disc)
                show(player, pos, tier, discs)
            }, null)
        }
    }

    private fun play(player: Player, pos: BlockPos, shuffle: Boolean) {
        onRegion(pos) { block ->
            val (state, tier) = storageKind(block) ?: return@onRegion
            val playlist = Playlist(songsOf(stored(state), tier), shuffle)
            val first = playlist.first() ?: return@onRegion player.sendMessage(JukeboxMessages.playlistEmpty())
            // One thing at a time: a vanilla jukebox pops its record out, an Admin Jukebox its inserted disc.
            if (tier == null) { if (state.hasRecord()) state.eject() } else releaseInserted(block)
            val volume = state.persistentDataContainer.get(JukeboxKeys.VOLUME, PersistentDataType.FLOAT) ?: music.defaultVolume
            player.scheduler.run(plugin, { player.closeInventory() }, null)
            music.play(player, first, JukeboxStart(pos, volume, null, null, playlist))
        }
    }

    // ---------------------------------------------------------------- vanilla jukeboxes (region thread)

    /**
     * Sneak + right-click a vanilla jukebox with an empty hand: its storage page (vanilla would eject the record).
     * Everything else stays vanilla; putting a record in stops a playlist playing there.
     */
    @EventHandler(priority = EventPriority.HIGH)
    fun onInteract(event: PlayerInteractEvent) {
        if (event.action != Action.RIGHT_CLICK_BLOCK || event.hand != EquipmentSlot.HAND) return
        val block = event.clickedBlock ?: return
        if (block.type != Material.JUKEBOX) return
        val state = block.getState(false) as? Jukebox ?: return
        if (JukeboxItems.tierOf(state) != null) return // Admin and Custom Jukeboxes: JukeboxMenu
        if (event.useInteractedBlock() == Event.Result.DENY) return // e.g. claimed by a protection plugin
        val player = event.player
        val pos = BlockPos.of(block)
        // Switched off (disc-storage.enabled: false): sneaking does what it does in vanilla.
        if (settings().discStorage && player.isSneaking && player.inventory.itemInMainHand.isEmpty) {
            event.setUseInteractedBlock(Event.Result.DENY)
            event.setUseItemInHand(Event.Result.DENY)
            val discs = stored(state)
            show(player, pos, null, discs)
            return
        }
        if (JukeboxItems.discSong(player.inventory.itemInMainHand) != null && !state.hasRecord() && music.playlistPlayingAt(pos)) {
            music.stopAt(pos)
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onBreak(event: BlockBreakEvent) {
        val block = event.block
        if (block.type != Material.JUKEBOX) return
        val state = block.getState(false) as? Jukebox ?: return
        if (JukeboxItems.tierOf(state) != null) return // Admin Jukebox: JukeboxMenu.onBreak drops its discs
        dropStored(block)
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onEntityExplode(event: EntityExplodeEvent) {
        event.blockList().filter { it.type == Material.JUKEBOX }.forEach(::dropStored)
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onBlockExplode(event: BlockExplodeEvent) {
        event.blockList().filter { it.type == Material.JUKEBOX }.forEach(::dropStored)
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onBurn(event: BlockBurnEvent) {
        if (event.block.type == Material.JUKEBOX) dropStored(event.block)
    }

    // ---------------------------------------------------------------- helpers

    private fun closeViewers(pos: BlockPos) {
        for (viewer in Bukkit.getOnlinePlayers()) {
            viewer.scheduler.run(plugin, {
                val holder = viewer.openInventory.topInventory.getHolder(false) as? Holder
                if (holder?.pos == pos) viewer.closeInventory()
            }, null)
        }
    }

    private fun onRegion(pos: BlockPos, action: (Block) -> Unit) {
        val location = pos.location() ?: return
        if (!plugin.isEnabled) return
        plugin.server.regionScheduler.execute(plugin, location) { action(location.block) }
    }

    /** Runs on [player]'s thread. */
    private fun give(player: Player, item: ItemStack) {
        player.inventory.addItem(item).values.forEach { player.world.dropItemNaturally(player.location, it) }
    }

    companion object {
        const val CAPACITY = 18
        private const val PLAY = 45
        private const val SHUFFLE = 46
        private const val STOP = 47
        private const val BACK = 49
        private const val INFO = 53
    }
}
