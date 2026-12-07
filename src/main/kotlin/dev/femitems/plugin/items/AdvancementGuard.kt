package dev.femitems.plugin.items

import com.destroystokyo.paper.event.player.PlayerAdvancementCriterionGrantEvent
import org.bukkit.Material
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener

/**
 * Vanilla "get this item" advancements only look at the item type, so a custom item made from iron armour gave
 * "Suit Up", boss armour made from netherite gave "Cover Me in Debris", and so on. This cancels those criteria when
 * custom items are what would complete them; a real vanilla item still counts. Players with none of the items at all
 * are left alone, so `/advancement grant` keeps working. Off with `custom-items-count-for-advancements: true`.
 * Runs on the player's own thread (Folia).
 */
class AdvancementGuard(private val items: CustomItemService) : Listener {

    /** `custom-items-count-for-advancements` from config.yml, swapped on reload. */
    @Volatile
    var customItemsCount: Boolean = false

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onCriterion(event: PlayerAdvancementCriterionGrantEvent) {
        if (customItemsCount) return
        val rule = RULES[event.advancement.key.key] ?: return
        val held = event.player.inventory.contents.mapNotNull { stack ->
            if (stack == null || stack.type !in rule.materials) null else Held(stack.type, items.idOf(stack) != null)
        }
        if (onlyCustom(rule, held)) event.isCancelled = true
    }

    /** One inventory item that matters to a rule: its type and whether it is a custom item. */
    data class Held(val material: Material, val custom: Boolean)

    /** A vanilla advancement that is earned by having [materials] (any one, or every one when [all]). */
    data class Rule(val materials: Set<Material>, val all: Boolean = false)

    companion object {
        private fun any(vararg materials: Material) = Rule(materials.toSet())

        /** Advancement keys (minecraft namespace) whose criteria only check for these item types. */
        val RULES: Map<String, Rule> = mapOf(
            "story/obtain_armor" to any(Material.IRON_HELMET, Material.IRON_CHESTPLATE, Material.IRON_LEGGINGS, Material.IRON_BOOTS),
            "story/shiny_gear" to any(Material.DIAMOND_HELMET, Material.DIAMOND_CHESTPLATE, Material.DIAMOND_LEGGINGS, Material.DIAMOND_BOOTS),
            "nether/netherite_armor" to Rule(
                setOf(Material.NETHERITE_HELMET, Material.NETHERITE_CHESTPLATE, Material.NETHERITE_LEGGINGS, Material.NETHERITE_BOOTS),
                all = true,
            ),
            "husbandry/obtain_netherite_hoe" to any(Material.NETHERITE_HOE),
            "end/elytra" to any(Material.ELYTRA),
            "story/iron_tools" to any(Material.IRON_PICKAXE),
            "story/upgrade_tools" to any(Material.STONE_PICKAXE),
            "story/mine_diamond" to any(Material.DIAMOND),
            "story/smelt_iron" to any(Material.IRON_INGOT),
        )

        /**
         * True when the player's items would complete [rule] only because of custom items: vanilla items alone
         * don't, but vanilla and custom together do.
         */
        fun onlyCustom(rule: Rule, held: List<Held>): Boolean {
            fun completes(items: List<Held>): Boolean {
                val types = items.mapTo(HashSet()) { it.material }
                return if (rule.all) types.containsAll(rule.materials) else types.any { it in rule.materials }
            }
            return completes(held) && !completes(held.filter { !it.custom })
        }
    }
}
