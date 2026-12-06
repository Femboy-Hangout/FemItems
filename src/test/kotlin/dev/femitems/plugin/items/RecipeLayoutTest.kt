package dev.femitems.plugin.items

import dev.femitems.plugin.CookingMachine
import dev.femitems.plugin.CookingRecipeDefinition
import dev.femitems.plugin.Ingredient
import dev.femitems.plugin.ItemDefinition
import dev.femitems.plugin.ShapedRecipeDefinition
import dev.femitems.plugin.ShapelessRecipeDefinition
import dev.femitems.plugin.SmithingRecipeDefinition
import org.bukkit.Material
import kotlin.test.Test
import kotlin.test.assertEquals

class RecipeLayoutTest {
    private fun result(id: String?) = ItemDefinition(Material.PAPER, 1, customItem = id)
    private val iron = Ingredient.Vanilla(Material.IRON_INGOT)
    private val stick = Ingredient.Vanilla(Material.STICK)
    private val ruby = Ingredient.Custom("custom:ruby")

    @Test
    fun `a shaped recipe keeps its shape in the grid, spaces stay empty`() {
        val sword = ShapedRecipeDefinition("s", result("custom:sword"), listOf(" R ", " R ", " S "), mapOf('R' to ruby, 'S' to stick))
        assertEquals(mapOf(11 to ruby, 20 to ruby, 29 to stick), RecipeLayout.inputs(sword))
        val small = ShapedRecipeDefinition("t", result("custom:x"), listOf("II", "IS"), mapOf('I' to iron, 'S' to stick))
        assertEquals(mapOf(10 to iron, 11 to iron, 19 to iron, 20 to stick), RecipeLayout.inputs(small))
    }

    @Test
    fun `shapeless, cooking and smithing recipes`() {
        val shapeless = ShapelessRecipeDefinition("a", result("custom:x"), listOf(iron, ruby, stick, stick))
        assertEquals(mapOf(10 to iron, 11 to ruby, 12 to stick, 19 to stick), RecipeLayout.inputs(shapeless))
        val cooking = CookingRecipeDefinition("b", result("custom:x"), ruby, listOf(CookingMachine.FURNACE), 0f, 200)
        assertEquals(mapOf(20 to ruby), RecipeLayout.inputs(cooking))
        val smithing = SmithingRecipeDefinition("c", result("custom:x"), null, Ingredient.Vanilla(Material.NETHERITE_SWORD), ruby)
        assertEquals(mapOf(20 to Ingredient.Vanilla(Material.NETHERITE_SWORD), 21 to ruby), RecipeLayout.inputs(smithing))
        assertEquals("10s", RecipeLayout.seconds(200))
        assertEquals("2.5s", RecipeLayout.seconds(50))
    }

    @Test
    fun `recipes are grouped by their custom result`() {
        val a = ShapelessRecipeDefinition("a", result("custom:x"), listOf(iron))
        val b = ShapelessRecipeDefinition("b", result(null), listOf(iron))
        val c = ShapelessRecipeDefinition("c", result("custom:x"), listOf(stick))
        assertEquals(mapOf("custom:x" to listOf(a, c)), RecipeLayout.byResult(listOf(a, b, c)))
    }
}
