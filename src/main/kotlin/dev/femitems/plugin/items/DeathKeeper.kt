package dev.femitems.plugin.items

import com.destroystokyo.paper.event.player.PlayerPostRespawnEvent
import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.entity.PlayerDeathEvent
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.java.JavaPlugin

/**
 * What happens to custom items when a player dies, done first (LOWEST) so that whatever runs later - a graves
 * plugin like GravesX, a drop-changing plugin - only ever sees what should really drop:
 * - **Soulbound and personal items** are taken out of both the drops and the inventory (a graves plugin may read
 *   either), saved on the player, and put back in the same slots when they respawn. Saved on the player, they
 *   survive a crash or logging out on the death screen.
 * - **Skins** come off the items that drop, the inventory copies too, so a skin never ends up in a grave.
 *
 * Deaths that keep the inventory are left alone. Threading: every handler runs on the player's own thread.
 */
class DeathKeeper(private val plugin: JavaPlugin, private val items: CustomItemService) : Listener {
    /** On the player between death and respawn: the kept items (Paper's item bytes) and their inventory slots. */
    private val keptItemsKey = NamespacedKey(plugin, "kept_on_death")
    private val keptSlotsKey = NamespacedKey(plugin, "kept_on_death_slots")

    @EventHandler(priority = EventPriority.LOWEST)
    fun onDeath(event: PlayerDeathEvent) {
        if (event.keepInventory) return
        val player = event.player
        val inventory = player.inventory
        val definitions = items.current.definitions
        val keptSlots = ArrayList<Int>()
        val kept = ArrayList<ItemStack>()
        for (slot in 0 until inventory.size) {
            val item = inventory.getItem(slot) ?: continue
            if (item.isEmpty) continue
            val definition = items.idOf(item)?.let { definitions[it] }
            val drop = event.drops.indexOfFirst { it.isSimilar(item) && it.amount == item.amount }
            if (definition != null && (definition.soulbound || definition.personal)) {
                if (drop >= 0) event.drops.removeAt(drop)
                keptSlots += slot
                kept += item.clone()
                inventory.setItem(slot, null)
            } else if (items.skinOf(item) != null) {
                // A skin comes off on death; the item itself drops as usual.
                if (drop >= 0) items.removeSkin(event.drops[drop])
                val bare = item.clone()
                items.removeSkin(bare)
                inventory.setItem(slot, bare)
            }
        }
        if (kept.isEmpty()) return
        // Anything still waiting from before (it can't normally be) comes back too.
        pending(player)?.let { (slots, items) -> keptSlots.addAll(0, slots); kept.addAll(0, items) }
        val data = player.persistentDataContainer
        data.set(keptItemsKey, PersistentDataType.BYTE_ARRAY, ItemStack.serializeItemsAsBytes(kept))
        data.set(keptSlotsKey, PersistentDataType.INTEGER_ARRAY, keptSlots.toIntArray())
        // Folia fires no respawn event, so the death itself starts waiting for the player to be alive again.
        awaitAlive(player)
    }

    /**
     * Respawning gives the kept items back (Paper). Folia fires no respawn events, so [onDeath] also starts
     * [awaitAlive]; whichever comes first gives the items back, the others find nothing left.
     */
    @EventHandler
    fun onRespawn(event: org.bukkit.event.player.PlayerRespawnEvent) {
        awaitAlive(event.player)
    }

    /**
     * Checks on the player's own thread every quarter second until they're alive again, then gives the kept items
     * back. Stops when they log out (joining gives them back) or after 5 minutes on the death screen (the next
     * death or join gives them back then).
     */
    private fun awaitAlive(player: Player) {
        var tries = 0
        player.scheduler.runAtFixedRate(plugin, { task ->
            when {
                !player.isOnline -> task.cancel()
                !player.isDead -> { task.cancel(); giveBack(player) }
                ++tries >= 1200 -> task.cancel()
            }
        }, null, 5L, 5L)
    }

    @EventHandler
    fun onPostRespawn(event: PlayerPostRespawnEvent) = giveBack(event.player)

    /** A player who logged out on the death screen respawns on joining; this catches any other way back in alive. */
    @EventHandler
    fun onJoin(event: PlayerJoinEvent) {
        if (!event.player.isDead) giveBack(event.player)
    }

    private fun pending(player: Player): Pair<List<Int>, List<ItemStack>>? {
        val data = player.persistentDataContainer
        val bytes = data.get(keptItemsKey, PersistentDataType.BYTE_ARRAY) ?: return null
        val stacks = runCatching { ItemStack.deserializeItemsFromBytes(bytes).toList() }.getOrElse { return null }
        val slots = data.get(keptSlotsKey, PersistentDataType.INTEGER_ARRAY)?.toList().orEmpty()
        return slots to stacks
    }

    /** Puts the kept items back: in their own slot when it's free, else anywhere, else at the player's feet. */
    private fun giveBack(player: Player) {
        val (slots, stacks) = pending(player) ?: return
        val data = player.persistentDataContainer
        data.remove(keptItemsKey)
        data.remove(keptSlotsKey)
        val inventory = player.inventory
        val rest = ArrayList<ItemStack>()
        stacks.forEachIndexed { index, item ->
            if (item.isEmpty) return@forEachIndexed
            val slot = slots.getOrNull(index)
            if (slot != null && slot in 0 until inventory.size && inventory.getItem(slot)?.isEmpty != false) {
                inventory.setItem(slot, items.refreshed(item) ?: item)
            } else {
                rest += items.refreshed(item) ?: item
            }
        }
        if (rest.isNotEmpty()) {
            for (spill in inventory.addItem(*rest.toTypedArray()).values) player.world.dropItem(player.location, spill)
        }
    }
}
