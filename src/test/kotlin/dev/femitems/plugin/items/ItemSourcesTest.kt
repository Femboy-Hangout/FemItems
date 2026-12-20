package dev.femitems.plugin.items

import dev.femitems.plugin.CookingMachine
import dev.femitems.plugin.CookingRecipeDefinition
import dev.femitems.plugin.DropRule
import dev.femitems.plugin.Ingredient
import dev.femitems.plugin.ItemDefinition
import dev.femitems.plugin.MobRule
import dev.femitems.plugin.ShapedRecipeDefinition
import dev.femitems.plugin.ShapelessRecipeDefinition
import dev.femitems.plugin.SmithingRecipeDefinition
import org.bukkit.Material
import org.bukkit.entity.EntityType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ItemSourcesTest {
    private fun result(id: String?) = ItemDefinition(Material.PAPER, 1, customItem = id)
    private fun drop(id: String?, chance: Double) = DropRule(Material.PAPER, 1, 1, chance, customItem = id)
    private val names = mapOf("custom:platinum_ingot" to "Platinum Ingot", "custom:stone_platinum_ore" to "Stone Platinum Ore")

    @Test
    fun `recipes and drops become plain how-to-get lines`() {
        val recipes = listOf(
            ShapedRecipeDefinition("a", result("custom:emberblade"), listOf("I"), mapOf('I' to Ingredient.Vanilla(Material.IRON_SWORD))),
            ShapelessRecipeDefinition("b", result("custom:emberblade"), listOf(Ingredient.Vanilla(Material.STICK))), // same line once
            CookingRecipeDefinition("c", result("custom:platinum_ingot"), Ingredient.Custom("custom:stone_platinum_ore"),
                listOf(CookingMachine.FURNACE, CookingMachine.BLAST_FURNACE), 1f, 200),
            SmithingRecipeDefinition("d", result("custom:platinum_sword"), null, Ingredient.Vanilla(Material.NETHERITE_SWORD), Ingredient.Custom("custom:platinum_ingot")),
            ShapedRecipeDefinition("e", result(null), listOf("I"), mapOf('I' to Ingredient.Vanilla(Material.DIRT))), // vanilla result: ignored
        )
        val bosses = listOf("molten_warden", "cosmic_wraith", "frost_jarl", "storm_ronin", "venom_stalker").map { id ->
            MobRule(id, EntityType.ZOMBIE, "", "forsaken.$id", listOf(drop("custom:platinum_nugget", 0.25)))
        }
        val mobs = bosses + listOf(
            MobRule("molten_warden_weapon", EntityType.HUSK, "", "forsaken.molten_warden", listOf(drop("custom:molten_mace", 0.12))),
            MobRule("vanilla_spider", EntityType.SPIDER, "", null, listOf(drop("custom:silk", 0.035), drop(null, 0.5))),
        )
        val lines = ItemSources.describe(recipes, mobs) { names[it] }
        assertEquals(listOf("Crafting table"), lines["custom:emberblade"])
        assertEquals(listOf("Furnace / Blast Furnace: smelt Stone Platinum Ore"), lines["custom:platinum_ingot"])
        assertEquals(listOf("Smithing table: Netherite Sword + Platinum Ingot"), lines["custom:platinum_sword"])
        assertEquals(listOf("Dropped by Molten Warden, Cosmic Wraith, Frost Jarl and 2 more (25%)"), lines["custom:platinum_nugget"])
        assertEquals(listOf("Dropped by Molten Warden Weapon (12%)"), lines["custom:molten_mace"])
        assertEquals(listOf("Dropped by Spider (3.5%)"), lines["custom:silk"]) // an ordinary mob is named by its type
        assertNull(lines["custom:unknown"])
    }

    @Test
    fun `a skin is unlocked with its voucher, which shows how to get it`() {
        val mobs = listOf(MobRule("storm_ronin", EntityType.ZOMBIE, "", "forsaken.storm_ronin", listOf(drop("custom:storm_voucher", 0.025))))
        val lines = ItemSources.describe(emptyList(), mobs, mapOf("custom:storm_voucher" to "custom:storm_wings")) {
            mapOf("custom:storm_voucher" to "Storm Wings Skin Voucher")[it]
        }
        assertEquals(listOf("Dropped by Storm Ronin (2.5%)"), lines["custom:storm_voucher"])
        assertEquals(listOf("Unlocked with the Storm Wings Skin Voucher", "Dropped by Storm Ronin (2.5%)"), lines["custom:storm_wings"])
    }

    @Test
    fun `an ingredient that is not loaded shows its id`() {
        val recipe = SmithingRecipeDefinition("d", result("custom:x"), null, Ingredient.Custom("custom:gone"), null)
        assertEquals(listOf("Smithing table: custom:gone"), ItemSources.describe(listOf(recipe), emptyList()) { null }["custom:x"])
    }
}
