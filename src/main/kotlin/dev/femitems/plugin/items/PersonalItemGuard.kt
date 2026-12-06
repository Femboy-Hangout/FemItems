package dev.femitems.plugin.items

import dev.femitems.plugin.Messages
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.entity.Allay
import org.bukkit.entity.ItemFrame
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.entity.EntityPickupItemEvent
import org.bukkit.event.inventory.ClickType
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryDragEvent
import org.bukkit.event.player.PlayerArmorStandManipulateEvent
import org.bukkit.event.player.PlayerDropItemEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.ItemStack

/**
 * `personal: true` items (cosmetics like elytra skins) belong to one player, like ItemsAdder's account-bound items.
 * The owner is stamped when they first get it ([CustomItemService.bind]). After that it can't leave them:
 * - no dropping it, and nobody else (players or mobs) can pick it up;
 * - no putting it into chests, shulker boxes, hoppers, furnaces, trades, horse or minecart inventories, bundles,
 *   item frames, allays, armour stands, decorated pots or shelves. Their own ender chest, crafting, anvil, smithing,
 *   grindstone and enchanting tables are fine (those give it back);
 * - it is kept on death ([ItemPerkService.onDeath]).
 * Creative mode is not limited (staff). Runs on the player's own thread (Folia).
 */
class PersonalItemGuard(private val items: CustomItemService) : Listener {

    private fun personal(item: ItemStack?) = items.isPersonal(item)

    private fun limited(player: Player) = player.gameMode != GameMode.CREATIVE

    private fun block(player: Player) = player.sendActionBar(Messages.personalBlocked())

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onDrop(event: PlayerDropItemEvent) {
        if (!personal(event.itemDrop.itemStack) || !limited(event.player)) return
        event.isCancelled = true
        block(event.player)
    }

    /** Only the owner may pick a personal item up (and binds it if it was never bound). */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onPickup(event: EntityPickupItemEvent) {
        val stack = event.item.itemStack
        if (!personal(stack)) return
        val player = event.entity as? Player
        val owner = items.ownerOf(stack)
        if (player == null || (owner != null && owner != player.uniqueId)) {
            event.isCancelled = true
            return
        }
        if (owner == null && items.bind(stack, player)) event.item.itemStack = stack
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onClick(event: InventoryClickEvent) {
        val player = event.whoClicked as? Player ?: return
        if (!limited(player)) return
        val cursor = event.cursor
        val current = event.currentItem
        // Bundles: neither the personal item into a bundle, nor a bundle picking it up.
        if ((personal(cursor) && isBundle(current)) || (personal(current) && isBundle(cursor))) return cancel(event, player)
        val top = event.view.topInventory
        if (!foreign(top)) return
        val inTop = event.rawSlot in 0 until top.size
        val blocked = when {
            inTop && personal(cursor) -> true
            inTop && event.click == ClickType.NUMBER_KEY && event.hotbarButton >= 0 -> personal(player.inventory.getItem(event.hotbarButton))
            inTop && event.click == ClickType.SWAP_OFFHAND -> personal(player.inventory.itemInOffHand)
            !inTop && event.isShiftClick -> personal(current)
            else -> false
        }
        if (blocked) cancel(event, player)
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onDrag(event: InventoryDragEvent) {
        val player = event.whoClicked as? Player ?: return
        if (!limited(player) || !personal(event.oldCursor)) return
        val top = event.view.topInventory
        if (foreign(top) && event.rawSlots.any { it < top.size }) {
            event.isCancelled = true
            block(player)
        }
    }

    /** Item frames and allays take the held item. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onInteractEntity(event: PlayerInteractEntityEvent) {
        val player = event.player
        if (!limited(player) || (event.rightClicked !is ItemFrame && event.rightClicked !is Allay)) return
        if (personal(player.inventory.getItem(event.hand))) {
            event.isCancelled = true
            block(player)
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onArmorStand(event: PlayerArmorStandManipulateEvent) {
        if (limited(event.player) && personal(event.playerItem)) {
            event.isCancelled = true
            block(event.player)
        }
    }

    /** Blocks that store the held item on a right-click. */
    @EventHandler(priority = EventPriority.LOW)
    fun onInteractBlock(event: PlayerInteractEvent) {
        if (event.action != Action.RIGHT_CLICK_BLOCK || !limited(event.player)) return
        val block = event.clickedBlock ?: return
        if (!storesHeldItem(block.type) || !personal(event.item)) return
        event.setUseInteractedBlock(org.bukkit.event.Event.Result.DENY)
        event.setUseItemInHand(org.bukkit.event.Event.Result.DENY)
        block(event.player)
    }

    private fun cancel(event: InventoryClickEvent, player: Player) {
        event.isCancelled = true
        block(player)
    }

    companion object {
        /** Inventories that hand the item straight back to the same player. */
        private val OWN = setOf("CRAFTING", "PLAYER", "CREATIVE", "ENDER_CHEST", "WORKBENCH", "ANVIL", "SMITHING", "GRINDSTONE", "ENCHANTING")

        fun foreign(top: Inventory): Boolean = top.type.name !in OWN

        fun isBundle(item: ItemStack?): Boolean = item != null && item.type.name.endsWith("BUNDLE")

        fun storesHeldItem(type: Material): Boolean = type.name.endsWith("_SHELF") || type in STORING_BLOCKS

        private val STORING_BLOCKS = setOf(
            Material.DECORATED_POT, Material.CHISELED_BOOKSHELF, Material.LECTERN, Material.JUKEBOX,
            Material.CAMPFIRE, Material.SOUL_CAMPFIRE, Material.COMPOSTER,
        )
    }
}
