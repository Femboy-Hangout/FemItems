package dev.femitems.plugin.items

import com.destroystokyo.paper.event.player.PlayerArmorChangeEvent
import io.papermc.paper.datacomponent.DataComponentTypes
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryCloseEvent
import org.bukkit.event.inventory.InventoryOpenEvent
import org.bukkit.event.player.PlayerArmorStandManipulateEvent
import org.bukkit.event.player.PlayerDropItemEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerItemHeldEvent
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.player.PlayerSwapHandItemsEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.java.JavaPlugin

/** Pure parts of selected skins, unit-tested without a server. */
object SkinSelections {
    /** The saved form on the player: skin ids separated by commas. */
    fun parse(raw: String?): List<String> =
        raw?.split(',')?.map(String::trim)?.filter(String::isNotEmpty)?.distinct() ?: emptyList()

    fun format(ids: List<String>): String = ids.joinToString(",")

    /** Selecting [id] (for [material]) replaces any selected skin for the same material; [materialOf] knows each skin's. */
    fun select(current: List<String>, id: String, material: Material, materialOf: (String) -> Material?): List<String> =
        current.filter { it != id && materialOf(it) != material } + id

    /** Which slots show a selected skin for [material]: its worn slot for wearables (elytra: chest), else the hands. */
    fun showSlots(wornSlot: EquipmentSlot?): Set<EquipmentSlot> = when (wornSlot) {
        null, EquipmentSlot.HAND, EquipmentSlot.OFF_HAND -> setOf(EquipmentSlot.HAND, EquipmentSlot.OFF_HAND)
        else -> setOf(wornSlot)
    }
}

/**
 * Selected skins: a player picks a skin once (a cosmetics menu calls [select] through the API, or
 * `/femitems skin select`) and it shows on whatever matching item they wear, an elytra skin on any elytra in the
 * chest slot (other skins on the item in hand), until it is deselected. The choice is saved on the player.
 *
 * The skin only lives on an item while it sits in that slot: it is marked as a selected skin (not bound to anyone)
 * and comes off as soon as the item is clicked, moved, dropped, stored, put on an armour stand or frame, or the
 * player dies or leaves, so nobody else ends up with it and spare items stay free. A repeating check per player
 * (their own scheduler, Folia-safe) puts it back on whatever is in the slot.
 */
class SkinSelectionService(private val plugin: JavaPlugin, private val items: CustomItemService) : Listener {
    private val selectedKey = NamespacedKey(plugin, "selected_skins")

    enum class SelectResult { SELECTED, UNKNOWN_SKIN, LOCKED }

    /** The skins [player] has selected (saved on them), in the order they picked them. */
    fun selected(player: Player): List<String> =
        SkinSelections.parse(player.persistentDataContainer.get(selectedKey, PersistentDataType.STRING))

    private fun save(player: Player, ids: List<String>) {
        if (ids.isEmpty()) player.persistentDataContainer.remove(selectedKey)
        else player.persistentDataContainer.set(selectedKey, PersistentDataType.STRING, SkinSelections.format(ids))
    }

    private fun skin(id: String): CustomItemDefinition? = items.skins().firstOrNull { it.id == id.lowercase() }

    /** Selects [skinId] for [player] (replacing their skin for the same item type) and shows it. Player's thread. */
    fun select(player: Player, skinId: String): SelectResult {
        val definition = skin(skinId) ?: return SelectResult.UNKNOWN_SKIN
        if (!player.hasPermission(definition.skinPermission)) return SelectResult.LOCKED
        save(player, SkinSelections.select(selected(player), definition.id, definition.material) { skin(it)?.material })
        sync(player)
        return SelectResult.SELECTED
    }

    /** Deselects [skinId], or every selected skin when null, and takes it off. @return false if nothing was selected. Player's thread. */
    fun deselect(player: Player, skinId: String?): Boolean {
        val current = selected(player)
        val left = if (skinId == null) emptyList() else current.filter { it != skinId.lowercase() }
        if (left.size == current.size) return false
        save(player, left)
        sync(player)
        return true
    }

    /**
     * Puts each selected skin on the matching item in its slot and takes selected skins off everything else in the
     * player's inventory (and cursor). A skin whose permission was taken away doesn't show (it stays selected and
     * comes back if they get it again). Player's thread.
     */
    fun sync(player: Player) {
        if (!player.isValid) return
        val skins = items.skins()
        if (skins.isEmpty()) return // a removed skin comes off on join (CustomItemService.dropUnknownSkins)
        val materials = skins.mapTo(HashSet()) { it.material }
        val wanted = HashMap<Pair<Material, EquipmentSlot>, String>()
        for (id in selected(player)) {
            val definition = skins.firstOrNull { it.id == id } ?: continue
            if (!player.hasPermission(definition.skinPermission)) continue
            for (slot in SkinSelections.showSlots(wornSlot(definition.material))) wanted[definition.material to slot] = definition.id
        }
        val inventory = player.inventory
        val bySlot = mapOf(
            36 to EquipmentSlot.FEET, 37 to EquipmentSlot.LEGS, 38 to EquipmentSlot.CHEST,
            39 to EquipmentSlot.HEAD, 40 to EquipmentSlot.OFF_HAND, inventory.heldItemSlot to EquipmentSlot.HAND,
        )
        for (index in 0 until inventory.size) {
            val item = inventory.getItem(index) ?: continue
            if (item.isEmpty || item.type !in materials) continue
            val want = bySlot[index]?.let { wanted[item.type to it] }
            val current = items.skinOf(item)
            val auto = items.isAutoSkin(item)
            if (current != null && !auto) continue // put on by hand with `skin apply`: leave it
            if (current == want) continue
            if (auto) items.removeSkin(item)
            if (want != null) items.applySkin(item, want, player, auto = true)
            inventory.setItem(index, item)
        }
        strip(player.itemOnCursor)?.let(player::setItemOnCursor)
    }

    private fun wornSlot(material: Material): EquipmentSlot? =
        material.getDefaultData(DataComponentTypes.EQUIPPABLE)?.slot()

    /** A copy of [item] without its selected skin, or null if it has none. */
    private fun strip(item: ItemStack?): ItemStack? {
        if (!items.isAutoSkin(item)) return null
        val copy = item!!.clone()
        items.removeSkin(copy)
        return copy
    }

    private fun stripAll(inventory: Inventory) {
        for (index in 0 until inventory.size) strip(inventory.getItem(index))?.let { inventory.setItem(index, it) }
    }

    private fun stripHands(player: Player) {
        val equipment = player.equipment
        for (slot in listOf(EquipmentSlot.HAND, EquipmentSlot.OFF_HAND)) strip(equipment.getItem(slot))?.let { equipment.setItem(slot, it) }
    }

    private fun syncSoon(player: Player) {
        player.scheduler.run(plugin, { _ -> sync(player) }, null)
    }

    /** Starts the check for players already online (on enable, e.g. after a plugin reload). */
    fun startOnline() {
        for (player in plugin.server.onlinePlayers) player.scheduler.run(plugin, { _ -> start(player) }, null)
    }

    private fun start(player: Player) {
        sync(player)
        player.scheduler.runAtFixedRate(plugin, { _ -> sync(player) }, null, STEP, STEP)
    }

    @EventHandler
    fun onJoin(event: PlayerJoinEvent) = start(event.player)

    /** Off before the player is saved, so nothing is left wearing it while they are away (or if FemItems is removed). */
    @EventHandler
    fun onQuit(event: PlayerQuitEvent) = stripAll(event.player.inventory)

    @EventHandler(priority = EventPriority.MONITOR)
    fun onArmor(event: PlayerArmorChangeEvent) = syncSoon(event.player)

    @EventHandler(priority = EventPriority.MONITOR)
    fun onHeld(event: PlayerItemHeldEvent) = syncSoon(event.player)

    @EventHandler(priority = EventPriority.MONITOR)
    fun onSwapHands(event: PlayerSwapHandItemsEvent) = syncSoon(event.player)

    /** A clicked item loses the skin before it moves anywhere; the check puts it back if it lands in the slot again. */
    @EventHandler(priority = EventPriority.LOWEST)
    fun onClick(event: InventoryClickEvent) {
        val player = event.whoClicked as? Player ?: return
        strip(event.currentItem)?.let { event.currentItem = it }
        if (event.hotbarButton >= 0) {
            val inventory = player.inventory
            strip(inventory.getItem(event.hotbarButton))?.let { inventory.setItem(event.hotbarButton, it) }
        }
        if (event.click == org.bukkit.event.inventory.ClickType.SWAP_OFFHAND) stripHands(player)
        syncSoon(player)
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun onDrop(event: PlayerDropItemEvent) {
        val drop = event.itemDrop
        strip(drop.itemStack)?.let { drop.itemStack = it }
    }

    /** Containers: anything that slipped in still wearing a selected skin loses it. */
    @EventHandler(priority = EventPriority.MONITOR)
    fun onOpen(event: InventoryOpenEvent) {
        if (event.inventory.getHolder(false) !is Player) stripAll(event.inventory)
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onClose(event: InventoryCloseEvent) {
        if (event.inventory.getHolder(false) !is Player) stripAll(event.inventory)
        (event.player as? Player)?.let(::syncSoon)
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun onArmorStand(event: PlayerArmorStandManipulateEvent) = stripHands(event.player)

    /** Item frames, allays and the like take the held item. */
    @EventHandler(priority = EventPriority.LOWEST)
    fun onInteractEntity(event: PlayerInteractEntityEvent) = stripHands(event.player)

    /** Shelves and decorated pots take the held item. */
    @EventHandler(priority = EventPriority.LOWEST)
    fun onInteractBlock(event: PlayerInteractEvent) {
        if (event.action != Action.RIGHT_CLICK_BLOCK) return
        val type = event.clickedBlock?.type ?: return
        if (type == Material.DECORATED_POT || type.name.endsWith("_SHELF")) stripHands(event.player)
    }

    private companion object {
        /** Ticks between checks. */
        const val STEP = 10L
    }
}
