package dev.femitems.plugin.jukebox

import dev.femitems.plugin.MessageTexts
import dev.femitems.plugin.bedrock.BedrockForms
import dev.femitems.plugin.bedrock.BedrockTexts
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Bukkit
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.block.Jukebox
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.entity.Player
import org.bukkit.event.Event
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryDragEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.InventoryHolder
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.java.JavaPlugin
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Custom Jukebox blocks and the jukebox GUI.
 *
 * Threading: block events run on the block's region thread, so they read and write the jukebox's
 * persistent data directly. GUI clicks run on the clicking player's thread; anything touching the jukebox
 * block from there hops to the block's `RegionScheduler`, and results come back via the player's
 * `EntityScheduler`. Playback changes go through [MusicService], which hops to the global region.
 */
class JukeboxMenu(
    private val plugin: JavaPlugin,
    private val music: MusicService,
    private val legacyDiscs: DepositedDiscStore,
    private val settings: () -> JukeboxSettings = { JukeboxSettings() },
    private val items: JukeboxCustomItems = JukeboxCustomItems.NONE,
) : Listener {

    enum class Page(private val key: String) {
        HOME("jukebox.menu.page-home"),
        SONGS("jukebox.menu.page-songs"),
        CUSTOM_DISCS("jukebox.menu.page-custom-discs"),
        DISCS("jukebox.menu.page-discs");

        val title: String get() = MessageTexts.words(key)
    }

    sealed interface MenuAction {
        /** [group]: the song group a [Page.SONGS] page lists (null: every song). */
        data class Open(val page: Page, val index: Int = 0, val group: String? = null) : MenuAction
        data class PlaySong(val songId: String, val adminOnly: Boolean) : MenuAction
        data object TogglePause : MenuAction
        data object ToggleShuffle : MenuAction
        data object Stop : MenuAction
        data class Volume(val delta: Float) : MenuAction
        data object Eject : MenuAction
        data class TakeLegacyDisc(val songId: String) : MenuAction
        data object OpenPlaylist : MenuAction
    }

    /** Identifies our inventories (instead of matching titles) and remembers the jukebox and slot actions. */
    class Holder(val jukebox: BlockPos?, val page: Page, val tier: JukeboxTier?) : InventoryHolder {
        val actions = HashMap<Int, MenuAction>()
        lateinit var backing: Inventory
        override fun getInventory(): Inventory = backing
    }

    /** What the GUI needs to know about a jukebox block; read on the block's region thread. */
    data class JukeboxSnapshot(val volume: Float, val inserted: ItemStack?, val trackId: String?, val tier: JukeboxTier)

    /** Opens an Admin Jukebox's disc storage page and drops a broken one's stored discs; set by [JukeboxFeature]. */
    @Volatile
    var openPlaylist: (Player, BlockPos) -> Unit = { _, _ -> }

    @Volatile
    var dropStored: (Block) -> Unit = {}

    init {
        music.discEjector = { pos, token -> onRegion(pos) { block -> ejectIfToken(block, token) } }
    }

    /** Pops out a disc inserted in a jukebox (before a playlist starts there). Region thread. */
    fun releaseInserted(block: Block) {
        takeDisc(block)?.let { ejectOnTop(block, it) }
    }

    // ---------------------------------------------------------------- GUI

    /** Opens the GUI for [player]; call on the player's thread. */
    fun open(player: Player, jukebox: BlockPos?, page: Page = Page.HOME, index: Int = 0, group: String? = null) {
        if (jukebox == null) {
            // /femjukebox gui is personal music.
            if (!JukeboxFeature.mayPlayPersonal(player)) return player.sendMessage(JukeboxMessages.personalLocked())
            show(player, null, page, null, index, group)
            return
        }
        onRegion(jukebox) { block ->
            val snapshot = snapshot(block) ?: return@onRegion
            player.scheduler.run(plugin, { show(player, jukebox, page, snapshot, index, group) }, null)
        }
    }

    /**
     * The songs a jukebox of [tier] lists (personal playback: [tier] null): every note song on an Admin Jukebox and
     * in personal music, a Custom Jukebox's own songs plus the earnable ones (covers). Locked ones are shown greyed.
     */
    private fun listedFor(tier: JukeboxTier?): List<Song> {
        val all = music.catalog.noteSongs
        if (tier != JukeboxTier.PLAYER) return all
        val current = settings()
        return all.filter { current.playerMayPlay(it) || !SongLibrary.isFree(it, current) }
    }

    /**
     * Whether [player] may pick [song] at a jukebox of [tier]: anything on an Admin Jukebox; a Custom Jukebox's own
     * songs, or an earnable song in the player's library; in personal music, free songs and their library.
     */
    private fun mayPick(player: Player, tier: JukeboxTier?, song: Song): Boolean {
        val current = settings()
        return when (tier) {
            JukeboxTier.ADMIN -> true
            JukeboxTier.PLAYER -> current.playerMayPlay(song) || (!SongLibrary.isFree(song, current) && SongLibrary.has(player, song, current))
            null -> SongLibrary.has(player, song, current)
        }
    }

    /** The songs [player] may pick at a jukebox of [tier]. */
    private fun songsFor(tier: JukeboxTier?, player: Player): List<Song> = listedFor(tier).filter { mayPick(player, tier, it) }

    private fun show(player: Player, jukebox: BlockPos?, page: Page, snapshot: JukeboxSnapshot?, index: Int = 0, group: String? = null) {
        val tier = snapshot?.tier
        val holder = Holder(jukebox, page, tier)
        val paged = page == Page.SONGS || page == Page.CUSTOM_DISCS
        // /femjukebox gui (no block) is personal playback with every song: just "Jukebox".
        val name = tier?.title ?: MessageTexts.words("jukebox.menu.jukebox")
        // A group's song page is titled with the group ("Jukebox • Originals").
        val pageTitle = if (page == Page.SONGS && group != null) SongCredits.groupName(group) else page.title
        val title = JukeboxItems.plain("$name • $pageTitle", NamedTextColor.LIGHT_PURPLE)
        val inventory = Bukkit.createInventory(holder, if (paged) 54 else 27, title)
        holder.backing = inventory
        fun put(slot: Int, item: ItemStack, action: MenuAction?) {
            inventory.setItem(slot, item)
            if (action != null) holder.actions[slot] = action
        }
        val admin = player.hasPermission(JukeboxFeature.ADMIN_PERMISSION)
        when (page) {
            Page.HOME -> {
                val current = if (jukebox != null) music.currentAt(jukebox) else music.current(player.uniqueId)
                put(10, button(Material.MUSIC_DISC_13, current?.let { MessageTexts.words("jukebox.menu.playing", "song" to it.title) } ?: MessageTexts.words("jukebox.menu.nothing-playing"),
                    MessageTexts.words("jukebox.menu.view-discs")), MenuAction.Open(Page.DISCS))
                put(12, button(Material.REDSTONE, MessageTexts.words("jukebox.menu.pause")), MenuAction.TogglePause)
                put(13, button(Material.COMPASS, MessageTexts.words("jukebox.menu.shuffle"),
                    MessageTexts.words(if (music.isShuffling(player.uniqueId)) "jukebox.menu.shuffle-on" else "jukebox.menu.shuffle-off")), MenuAction.ToggleShuffle)
                put(14, button(Material.BARRIER, MessageTexts.words("jukebox.menu.stop")), MenuAction.Stop)
                // The top row: one button per song group this jukebox has songs in, then the admin Custom discs page
                // (a Custom Jukebox only plays its own songs, and personal music only note songs, so they have
                // none). Centred, every other slot. A group with locked songs says how many are unlocked.
                val groupButtons = ArrayList<Pair<ItemStack, MenuAction>>()
                for ((group, songs) in SongGroups.grouped(listedFor(tier))) {
                    val open = songs.count { mayPick(player, tier, it) }
                    val lore = if (open < songs.size) MessageTexts.words("jukebox.menu.group-unlocked", "count" to open, "total" to songs.size)
                        else MessageTexts.words("jukebox.menu.group-songs", "count" to songs.size)
                    groupButtons += button(SongCredits.groupIcon(group), SongCredits.groupName(group), lore) to MenuAction.Open(Page.SONGS, 0, group)
                }
                if (groupButtons.isEmpty()) groupButtons += button(Material.BOOK, MessageTexts.words("jukebox.menu.browse")) to MenuAction.Open(Page.SONGS)
                if (admin && tier == JukeboxTier.ADMIN) {
                    groupButtons += button(Material.MUSIC_DISC_PIGSTEP, MessageTexts.words("jukebox.menu.custom-discs")) to MenuAction.Open(Page.CUSTOM_DISCS)
                }
                for ((slot, entry) in groupSlots(groupButtons.size).zip(groupButtons)) put(slot, entry.first, entry.second)
                val volume = snapshot?.volume ?: music.personalVolume(player.uniqueId)
                val label = "${Math.round(volume * 100f)}%"
                put(16, button(Material.MAGMA_CREAM, MessageTexts.words("jukebox.menu.volume-down", "volume" to label)), MenuAction.Volume(-0.1f))
                put(17, button(Material.GLOWSTONE_DUST, MessageTexts.words("jukebox.menu.volume-up", "volume" to label)), MenuAction.Volume(0.1f))
                // The Admin Jukebox also stores discs for a playlist (like vanilla jukeboxes; not the Custom Jukebox).
                if (tier == JukeboxTier.ADMIN && jukebox != null && settings().discStorage) {
                    put(22, button(Material.CHEST, MessageTexts.words("jukebox.menu.storage"), MessageTexts.words("jukebox.menu.storage-about")), MenuAction.OpenPlaylist)
                }
            }

            Page.SONGS, Page.CUSTOM_DISCS -> {
                val adminOnly = page == Page.CUSTOM_DISCS
                val songs = when {
                    adminOnly -> music.catalog.customDiscSongs
                    group != null -> listedFor(tier).filter { it.group == group }
                    else -> listedFor(tier)
                }
                // 45 songs a page, with Previous / Back / Next on the bottom row.
                val pages = ((songs.size + SONGS_PER_PAGE - 1) / SONGS_PER_PAGE).coerceAtLeast(1)
                val current = index.coerceIn(0, pages - 1)
                for ((slot, song) in songs.drop(current * SONGS_PER_PAGE).take(SONGS_PER_PAGE).withIndex()) {
                    if (!adminOnly && !mayPick(player, tier, song)) {
                        // Locked: greyed out, with how to unlock it, and not clickable.
                        put(slot, ItemStack(Material.GRAY_DYE).apply {
                            editMeta {
                                it.displayName(JukeboxItems.plain(song.title, NamedTextColor.GRAY))
                                it.lore(SongCredits.lore(song) + JukeboxItems.plain(MessageTexts.words("jukebox.menu.locked"), NamedTextColor.RED))
                            }
                        }, null)
                        continue
                    }
                    put(slot, ItemStack(JukeboxItems.discMaterial(song)).apply {
                        editMeta {
                            it.displayName(JukeboxItems.plain(song.title))
                            it.lore(SongCredits.lore(song))
                            it.addItemFlags(org.bukkit.inventory.ItemFlag.HIDE_ADDITIONAL_TOOLTIP)
                        }
                    }, MenuAction.PlaySong(song.id, adminOnly))
                }
                if (songs.isEmpty()) put(22, button(Material.PAPER, MessageTexts.words("jukebox.menu.no-songs")), null)
                if (current > 0) put(45, button(Material.SPECTRAL_ARROW, MessageTexts.words("menus.previous-page"),
                    MessageTexts.words("menus.page", "page" to current, "pages" to pages)), MenuAction.Open(page, current - 1, group))
                put(49, button(Material.ARROW, MessageTexts.words("menus.back")), MenuAction.Open(Page.HOME))
                if (current < pages - 1) put(53, button(Material.SPECTRAL_ARROW, MessageTexts.words("menus.next-page"),
                    MessageTexts.words("menus.page", "page" to current + 2, "pages" to pages)), MenuAction.Open(page, current + 1, group))
            }

            Page.DISCS -> {
                val inserted = snapshot?.inserted
                val legacy = legacyDiscs.get(player.uniqueId)
                when {
                    inserted != null -> put(13, inserted.clone().apply {
                        editMeta { it.lore(listOf(JukeboxItems.plain(MessageTexts.words("jukebox.menu.eject"), NamedTextColor.GRAY))) }
                    }, MenuAction.Eject)

                    legacy.isNotEmpty() -> legacy.mapNotNull(music.catalog::song).take(26).forEachIndexed { slot, song ->
                        put(slot, JukeboxItems.createDisc(song), MenuAction.TakeLegacyDisc(song.id))
                    }

                    else -> put(13, button(Material.PAPER, MessageTexts.words("jukebox.menu.no-disc")), null)
                }
                put(26, button(Material.ARROW, "Back"), MenuAction.Open(Page.HOME))
            }
        }
        if (showForm(player, title, inventory, holder)) return
        player.openInventory(inventory)
    }

    /**
     * Bedrock players get the same page as a form: one button per clickable slot (same order, same action), and
     * the slots without an action (e.g. "No disc inserted") as the form's text.
     */
    private fun showForm(player: Player, title: Component, inventory: Inventory, holder: Holder): Boolean {
        if (!BedrockForms.canUse(player)) return false
        val info = ArrayList<String>()
        val buttons = ArrayList<BedrockForms.Button>()
        for (slot in 0 until inventory.size) {
            val item = inventory.getItem(slot) ?: continue
            val action = holder.actions[slot]
            if (action == null) {
                info += BedrockForms.legacy(item.effectiveName())
                continue
            }
            val detail = item.lore()?.firstOrNull()?.let(BedrockTexts::plain)
            buttons += BedrockForms.Button(BedrockTexts.button(item, detail)) { perform(player, holder.jukebox, action) }
        }
        return BedrockForms.menu(plugin, player, BedrockForms.legacy(title), info.joinToString("\n"), buttons, null)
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
        if (event.clickedInventory != event.view.topInventory) return
        val action = holder.actions[event.slot] ?: return
        perform(player, holder.jukebox, action)
    }

    /** What a menu button does, from a chest click or a Bedrock form; on [player]'s thread. */
    private fun perform(player: Player, jukebox: BlockPos?, action: MenuAction) {
        when (action) {
            is MenuAction.Open -> open(player, jukebox, action.page, action.index, action.group)
            MenuAction.OpenPlaylist -> if (jukebox != null) openPlaylist(player, jukebox)
            MenuAction.TogglePause -> {
                music.togglePause(player, jukebox)
                // The chest stays open; a form closed on the press, so show it again.
                if (BedrockForms.canUse(player)) open(player, jukebox, Page.HOME)
            }
            MenuAction.ToggleShuffle -> {
                music.toggleShuffle(player)
                open(player, jukebox, Page.HOME)
            }
            MenuAction.Stop -> {
                music.stop(player, jukebox)
                if (BedrockForms.canUse(player)) open(player, jukebox, Page.HOME)
            }
            is MenuAction.Volume -> changeVolume(player, jukebox, action.delta)
            is MenuAction.PlaySong -> {
                player.closeInventory()
                if (action.adminOnly && !player.hasPermission(JukeboxFeature.ADMIN_PERMISSION)) return
                val song = music.catalog.song(action.songId) ?: return player.sendMessage(JukeboxMessages.unknownSong())
                if (jukebox == null) {
                    // The permission may have been taken away while the menu was open.
                    if (!JukeboxFeature.mayPlayPersonal(player)) return player.sendMessage(JukeboxMessages.personalLocked())
                    if (song.isResourcePackTrack) return player.sendMessage(JukeboxMessages.discOnlyTrack())
                    if (!mayPick(player, null, song)) return player.sendMessage(JukeboxMessages.songLocked(song.title))
                    music.play(player, song, null, songsFor(null, player).mapTo(HashSet(), Song::id))
                } else {
                    // The library lives on the player, so read what a Custom Jukebox lets them pick here, then go to
                    // the block's thread. Choosing a song at a jukebox replaces (ejects) whatever disc it holds.
                    val customAllowed = songsFor(JukeboxTier.PLAYER, player).mapTo(HashSet(), Song::id)
                    onRegion(jukebox) { block ->
                        val state = block.state as? Jukebox ?: return@onRegion
                        val tier = JukeboxItems.tierOf(state) ?: return@onRegion
                        if (tier == JukeboxTier.PLAYER && song.id !in customAllowed) {
                            player.sendMessage(JukeboxMessages.notOnThisJukebox())
                            return@onRegion
                        }
                        takeDisc(block)?.let { ejectOnTop(block, it) }
                        music.play(player, song, JukeboxStart(jukebox, volumeOf(state), null, if (tier == JukeboxTier.PLAYER) customAllowed else null))
                    }
                }
            }
            MenuAction.Eject -> {
                player.closeInventory()
                if (jukebox == null) return
                onRegion(jukebox) { block ->
                    val disc = takeDisc(block)
                    music.stop(player, jukebox, quiet = true)
                    if (disc != null) player.scheduler.run(plugin, { give(player, disc) }, null)
                }
            }
            is MenuAction.TakeLegacyDisc -> {
                player.closeInventory()
                val song = music.catalog.song(action.songId) ?: return
                if (legacyDiscs.remove(player.uniqueId, action.songId)) give(player, JukeboxItems.createDisc(song))
            }
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    fun onDrag(event: InventoryDragEvent) {
        if (event.view.topInventory.getHolder(false) is Holder) event.isCancelled = true
    }

    private fun changeVolume(player: Player, jukebox: BlockPos?, delta: Float) {
        if (jukebox == null) {
            music.adjustPersonalVolume(player, delta)
            open(player, null, Page.HOME)
            return
        }
        onRegion(jukebox) { block ->
            val state = block.state as? Jukebox ?: return@onRegion
            if (!JukeboxItems.isCustomJukebox(state)) return@onRegion
            val value = SoundResolver.stepVolume(volumeOf(state), delta)
            state.persistentDataContainer.set(JukeboxKeys.VOLUME, PersistentDataType.FLOAT, value)
            state.update(true, false)
            music.applyJukeboxVolume(jukebox, value)
            player.sendMessage(JukeboxMessages.volume(value))
            val snapshot = snapshot(block) ?: return@onRegion
            player.scheduler.run(plugin, { show(player, jukebox, Page.HOME, snapshot) }, null)
        }
    }

    /** What shuffle may pick next at a jukebox of [tier]: a Custom Jukebox's own songs, or everything. */
    private fun mayUseAdminJukebox(player: Player): Boolean =
        player.hasPermission(JukeboxFeature.USE_ADMIN_JUKEBOX_PERMISSION) || player.hasPermission(JukeboxFeature.ADMIN_PERMISSION)

    /** What shuffle may pick at a jukebox of [tier] that [player] started: a Custom Jukebox's songs for them, or all. */
    private fun allowedFor(tier: JukeboxTier, player: Player): Set<String>? =
        if (tier == JukeboxTier.PLAYER) songsFor(tier, player).mapTo(HashSet(), Song::id) else null

    /** Top-row slots for [count] group buttons: centred with a gap between them, or side by side when more than 5. */
    private fun groupSlots(count: Int): List<Int> =
        if (count <= 5) (0 until count).map { (9 - (2 * count - 1)) / 2 + 2 * it } else (0 until minOf(count, 9)).toList()

    // ---------------------------------------------------------------- block events (block's region thread)

    @EventHandler(ignoreCancelled = true)
    fun onPlace(event: BlockPlaceEvent) {
        val tier = JukeboxItems.tierOf(event.itemInHand, items, settings().playerJukeboxItem) ?: return
        val state = event.blockPlaced.state as? Jukebox ?: return
        state.persistentDataContainer.set(JukeboxKeys.CUSTOM_JUKEBOX, PersistentDataType.BYTE, tier.code)
        state.update(true, false)
    }

    @EventHandler(priority = EventPriority.HIGH)
    fun onInteract(event: PlayerInteractEvent) {
        if (event.action != Action.RIGHT_CLICK_BLOCK) return
        val block = event.clickedBlock ?: return
        if (block.type != Material.JUKEBOX) return
        val state = block.state as? Jukebox ?: return
        if (!JukeboxItems.isCustomJukebox(state)) return
        if (event.useInteractedBlock() == Event.Result.DENY) return // e.g. claimed by a protection plugin
        event.setUseInteractedBlock(Event.Result.DENY)
        event.setUseItemInHand(Event.Result.DENY)
        // Handle the main-hand event only (it fires first), using a disc from either hand.
        if (event.hand != EquipmentSlot.HAND) return

        val player = event.player
        val pos = BlockPos.of(block)
        val snapshot = snapshot(state)
        // An Admin Jukebox is staff-only: no menu, no discs in or out, nothing vanilla either.
        if (snapshot.tier == JukeboxTier.ADMIN && !mayUseAdminJukebox(player)) {
            player.sendMessage(JukeboxMessages.adminJukeboxLocked())
            return
        }
        val inventory = player.inventory
        val (hand, track) = listOf(EquipmentSlot.HAND, EquipmentSlot.OFF_HAND)
            .firstNotNullOfOrNull { slot -> JukeboxItems.trackFor(inventory.getItem(slot), music.catalog)?.let { slot to it } }
            ?: (null to null)
        // An already inserted disc is never replaced by clicking; the GUI's Discs page ejects it.
        if (snapshot.inserted != null || hand == null || track == null) {
            show(player, pos, Page.HOME, snapshot)
            return
        }
        // A Custom Jukebox only takes discs of its own songs (and covers the player unlocked); anything else stays in
        // the hand. (A right-click runs on the thread that owns both the player and the block.)
        if (snapshot.tier == JukeboxTier.PLAYER && !mayPick(player, JukeboxTier.PLAYER, track)) {
            player.sendMessage(JukeboxMessages.notOnThisJukebox())
            show(player, pos, Page.HOME, snapshot)
            return
        }

        val held = inventory.getItem(hand)
        val token = UUID.randomUUID().toString()
        val pdc = state.persistentDataContainer
        pdc.set(JukeboxKeys.INSERTED_DISC, PersistentDataType.BYTE_ARRAY, held.asOne().serializeAsBytes())
        pdc.set(JukeboxKeys.INSERTED_TRACK, PersistentDataType.STRING, track.id)
        pdc.set(JukeboxKeys.INSERTED_TOKEN, PersistentDataType.STRING, token)
        state.update(true, false)
        if (player.gameMode != GameMode.CREATIVE) inventory.setItem(hand, held.subtract())
        music.play(player, track, JukeboxStart(pos, snapshot.volume, token, allowedFor(snapshot.tier, player)))
    }

    @EventHandler(ignoreCancelled = true)
    fun onBreak(event: BlockBreakEvent) {
        val block = event.block
        if (block.type != Material.JUKEBOX) return
        val state = block.state as? Jukebox ?: return
        val tier = JukeboxItems.tierOf(state) ?: return
        val pos = BlockPos.of(block)
        music.stopAt(pos)
        closeViewers(pos)
        event.isDropItems = false
        if (event.player.gameMode != GameMode.CREATIVE) dropAt(block, dropFor(tier, event.player))
        takeDisc(block)?.let { dropAt(block, it) }
        dropStored(block)
    }

    /**
     * What a broken jukebox drops: the same kind of jukebox. An Admin Jukebox only stays one for admins; anyone
     * else gets a plain jukebox, so admin jukeboxes can't spread to players.
     */
    private fun dropFor(tier: JukeboxTier, breaker: Player): ItemStack = when (tier) {
        JukeboxTier.PLAYER -> JukeboxItems.createPlayerJukebox(items, settings().playerJukeboxItem)
        JukeboxTier.ADMIN ->
            if (breaker.hasPermission(JukeboxFeature.ADMIN_PERMISSION)) JukeboxItems.createJukebox() else ItemStack(Material.JUKEBOX)
    }

    @EventHandler
    fun onQuit(event: PlayerQuitEvent) {
        music.playerQuit(event.player.uniqueId)
    }

    private fun closeViewers(pos: BlockPos) {
        for (viewer in Bukkit.getOnlinePlayers()) {
            viewer.scheduler.run(plugin, {
                val holder = viewer.openInventory.topInventory.getHolder(false) as? Holder
                if (holder?.jukebox == pos) viewer.closeInventory()
            }, null)
        }
    }

    // ---------------------------------------------------------------- jukebox block data (region thread)

    private fun onRegion(pos: BlockPos, action: (Block) -> Unit) {
        val location = pos.location() ?: return
        if (!plugin.isEnabled) return
        plugin.server.regionScheduler.execute(plugin, location) { action(location.block) }
    }

    private fun snapshot(block: Block): JukeboxSnapshot? =
        (block.state as? Jukebox)?.takeIf(JukeboxItems::isCustomJukebox)?.let(::snapshot)

    private fun snapshot(state: Jukebox): JukeboxSnapshot {
        val pdc = state.persistentDataContainer
        return JukeboxSnapshot(volumeOf(state), readDisc(state), pdc.get(JukeboxKeys.INSERTED_TRACK, PersistentDataType.STRING),
            JukeboxItems.tierOf(state) ?: JukeboxTier.ADMIN)
    }

    private fun volumeOf(state: Jukebox): Float =
        state.persistentDataContainer.get(JukeboxKeys.VOLUME, PersistentDataType.FLOAT) ?: music.defaultVolume

    private fun readDisc(state: Jukebox): ItemStack? {
        val bytes = state.persistentDataContainer.get(JukeboxKeys.INSERTED_DISC, PersistentDataType.BYTE_ARRAY) ?: return null
        return try {
            ItemStack.deserializeBytes(bytes)
        } catch (e: IllegalArgumentException) {
            plugin.logger.warning("Could not read inserted custom disc: ${e.message}")
            null
        }
    }

    /** Removes and returns the disc stored in a custom jukebox, if any. */
    private fun takeDisc(block: Block): ItemStack? {
        val state = block.state as? Jukebox ?: return null
        val disc = readDisc(state)
        val pdc = state.persistentDataContainer
        if (disc == null && !pdc.has(JukeboxKeys.INSERTED_DISC)) return null
        pdc.remove(JukeboxKeys.INSERTED_DISC)
        pdc.remove(JukeboxKeys.INSERTED_TRACK)
        pdc.remove(JukeboxKeys.INSERTED_TOKEN)
        state.update(true, false)
        return disc
    }

    /** Ejects the stored disc only if it is still the one inserted for the playback that ended. */
    private fun ejectIfToken(block: Block, token: String) {
        val state = block.state as? Jukebox ?: return
        if (state.persistentDataContainer.get(JukeboxKeys.INSERTED_TOKEN, PersistentDataType.STRING) != token) return
        takeDisc(block)?.let { ejectOnTop(block, it) }
    }

    private fun dropAt(block: Block, item: ItemStack) {
        block.world.dropItemNaturally(block.location.add(0.5, 0.5, 0.5), item)
    }

    /** Pops an ejected disc out on top of the jukebox, like a vanilla jukebox does. */
    private fun ejectOnTop(block: Block, item: ItemStack) {
        block.world.dropItemNaturally(block.location.add(0.5, 1.01, 0.5), item)
    }

    /** Runs on [player]'s thread. */
    private fun give(player: Player, item: ItemStack) {
        player.inventory.addItem(item).values.forEach { player.world.dropItemNaturally(player.location, it) }
    }
}

private const val SONGS_PER_PAGE = 45

/**
 * Read-only compatibility for `deposited-discs.yml` from early FemJukebox versions (per-player lists of
 * song IDs). Players can still withdraw those discs from the GUI's Discs page; nothing new is added.
 */
class DepositedDiscStore(private val file: File, private val plugin: JavaPlugin) {
    private val discs = ConcurrentHashMap<UUID, List<String>>()

    fun load() {
        discs.clear()
        if (!file.isFile) return
        val yaml = YamlConfiguration.loadConfiguration(file)
        for (key in yaml.getKeys(false)) {
            val id = runCatching { UUID.fromString(key) }.getOrNull() ?: continue
            yaml.getStringList(key).takeIf(List<String>::isNotEmpty)?.let { discs[id] = it }
        }
    }

    fun get(player: UUID): List<String> = discs[player].orEmpty()

    fun remove(player: UUID, songId: String): Boolean {
        var removed = false
        discs.computeIfPresent(player) { _, list ->
            val index = list.indexOf(songId)
            if (index < 0) return@computeIfPresent list
            removed = true
            (list.take(index) + list.drop(index + 1)).ifEmpty { null }
        }
        if (removed) save()
        return removed
    }

    private fun save() {
        val snapshot = discs.toMap()
        plugin.server.asyncScheduler.runNow(plugin) {
            synchronized(this) {
                val yaml = YamlConfiguration()
                for ((id, list) in snapshot) yaml.set(id.toString(), list)
                runCatching { yaml.save(file) }.onFailure { plugin.logger.severe("Could not save deposited discs: ${it.message}") }
            }
        }
    }
}
