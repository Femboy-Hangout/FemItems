package dev.femitems.plugin.items

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.GameMode
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.inventory.PrepareAnvilEvent
import org.bukkit.inventory.AnvilInventory
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.Damageable
import org.bukkit.inventory.meta.Repairable
import org.bukkit.inventory.view.AnvilView
import org.bukkit.plugin.java.JavaPlugin

/**
 * Anvil repairs for custom items:
 * - **`repair-with`:** only that item repairs it (e.g. Platinum gear with Platinum Ingots). The anvil works out
 *   the same result as a vanilla repair: each item restores a quarter of the durability, costs one level, and
 *   only as many items as needed are used up. The material's own repair item no longer works (the item's
 *   `repairable` component is removed in [CustomItemService]).
 * - **Same base, different item:** a custom piece can't be repaired by combining it with a different item of the same
 *   material (a Reinforced helmet with a plain netherite or Platinum helmet). Two copies of the same custom
 *   item still combine like vanilla.
 *
 * Paper sends the whole anvil (vanilla's result included) to the client before [PrepareAnvilEvent], and a click holds back
 * the correction, so the decision is applied in the event with an immediate full resend (both packets reach the client
 * together, so nothing flickers), and again one tick later on the viewer's own scheduler (Folia: their region).
 */
class AnvilRepairService(private val plugin: JavaPlugin, private val items: CustomItemService) : Listener {
    private sealed interface Outcome {
        /** Vanilla's result is fine. */
        data object Vanilla : Outcome

        /** No result. */
        data object Blocked : Outcome

        data class Repair(val result: ItemStack, val levels: Int, val itemsUsed: Int) : Outcome
    }

    @EventHandler(priority = EventPriority.HIGH)
    fun onPrepareAnvil(event: PrepareAnvilEvent) {
        val view = event.view
        val outcome = outcome(event.inventory, view)
        if (outcome == Outcome.Vanilla) return
        // Paper has just sent vanilla's result to the client; put ours in the slot now and resend at once, so both
        // packets arrive together and the client never draws a result it can't take.
        apply(outcome, view) { result ->
            event.result = result
            event.inventory.setItem(2, result)
        }
        val player = view.player as? Player ?: return
        player.updateInventory()
        player.scheduler.run(plugin, { _ ->
            // Still at an anvil (Paper hands out a fresh inventory wrapper each time, so don't compare identity);
            // the outcome is worked out again from what is in it now.
            val open = player.openInventory as? AnvilView ?: return@run
            val again = outcome(open.topInventory, open)
            if (again != Outcome.Vanilla) {
                apply(again, open) { open.topInventory.setItem(2, it) }
                // Paper sends the whole anvil (with vanilla's result) before the event, and a click holds back the
                // correction; resend so the client shows what the server really has.
                player.updateInventory()
            }
        }, null)
    }

    private fun apply(outcome: Outcome, view: AnvilView, setResult: (ItemStack?) -> Unit) {
        when (outcome) {
            Outcome.Vanilla -> Unit
            Outcome.Blocked -> setResult(null)
            is Outcome.Repair -> {
                view.repairCost = outcome.levels
                val creative = (view.player as? Player)?.gameMode == GameMode.CREATIVE
                if (outcome.levels >= view.maximumRepairCost && !creative) {
                    setResult(null) // "Too Expensive!"
                } else {
                    view.repairItemCountCost = outcome.itemsUsed
                    setResult(outcome.result)
                }
            }
        }
    }

    private fun outcome(inventory: AnvilInventory, view: AnvilView): Outcome {
        val left = inventory.firstItem?.takeUnless(ItemStack::isEmpty) ?: return Outcome.Vanilla
        val right = inventory.secondItem?.takeUnless(ItemStack::isEmpty) ?: return Outcome.Vanilla // renaming only
        val leftId = items.idOf(left) ?: return Outcome.Vanilla
        val rightId = items.idOf(right)
        if (right.type == left.type) return if (rightId == leftId) Outcome.Vanilla else Outcome.Blocked
        val repairWith = items.current.definitions[leftId]?.repairWith ?: return Outcome.Vanilla
        val matches = if (repairWith.startsWith("minecraft:")) rightId == null && right.type.key.toString() == repairWith else rightId == repairWith
        if (!matches) return Outcome.Vanilla // enchanted books and the like

        val result = left.clone()
        val meta = result.itemMeta as? Damageable ?: return Outcome.Vanilla
        val maxDamage = if (meta.hasMaxDamage()) meta.maxDamage else left.type.maxDurability.toInt()
        val quarter = maxDamage / 4
        var damage = meta.damage
        var used = 0
        while (used < right.amount && quarter > 0 && damage > 0) {
            damage -= minOf(damage, quarter)
            used++
        }
        if (used == 0) return Outcome.Blocked // nothing to repair
        meta.damage = damage
        var levels = used
        // The rename box, as vanilla handles it alongside a repair.
        val rename = view.renameText
        val currentName = PlainTextComponentSerializer.plainText().serialize(left.effectiveName())
        if (rename != null && rename != currentName) {
            levels++
            meta.displayName(if (rename.isBlank()) null else Component.text(rename))
        }
        // Prior work: like vanilla, the cost grows with every anvil use (0, 1, 3, 7, 15, ...).
        val leftWork = (left.itemMeta as? Repairable)?.repairCost ?: 0
        val rightWork = (right.itemMeta as? Repairable)?.repairCost ?: 0
        (meta as? Repairable)?.repairCost = maxOf(leftWork, rightWork) * 2 + 1
        result.itemMeta = meta
        return Outcome.Repair(result, leftWork + rightWork + levels, used)
    }
}
