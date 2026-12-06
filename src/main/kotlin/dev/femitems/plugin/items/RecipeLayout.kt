package dev.femitems.plugin.items

import dev.femitems.plugin.CookingRecipeDefinition
import dev.femitems.plugin.Ingredient
import dev.femitems.plugin.RecipeDefinition
import dev.femitems.plugin.ShapedRecipeDefinition
import dev.femitems.plugin.ShapelessRecipeDefinition
import dev.femitems.plugin.SmithingRecipeDefinition

/**
 * Where a recipe's ingredients go in the item browser's 6-row recipe page (pure, unit-tested without a server):
 * a 3x3 crafting grid on rows 1-3 (columns 1-3), the furnace input in its middle, the smithing slots in a row
 * (template, base, addition), then an arrow and the result to the right.
 */
object RecipeLayout {
    /** The crafting grid, row by row. */
    val GRID = listOf(listOf(10, 11, 12), listOf(19, 20, 21), listOf(28, 29, 30))
    const val ARROW_SLOT = 23
    const val RESULT_SLOT = 25
    /** The station (crafting table, furnace, smithing table), top middle. */
    const val STATION_SLOT = 4
    private const val COOKING_SLOT = 20
    private val SMITHING_SLOTS = listOf(19, 20, 21)

    /** Every recipe per custom result id, in config.yml order; recipes with a vanilla result are left out. */
    fun byResult(recipes: List<RecipeDefinition>): Map<String, List<RecipeDefinition>> =
        recipes.filter { it.result.customItem != null }.groupBy { it.result.customItem!! }

    /** Slot -> ingredient for [recipe]; empty grid spots and empty smithing slots get nothing. */
    fun inputs(recipe: RecipeDefinition): Map<Int, Ingredient> {
        val slots = LinkedHashMap<Int, Ingredient>()
        when (recipe) {
            is ShapedRecipeDefinition -> recipe.shape.forEachIndexed { row, line ->
                line.forEachIndexed { column, symbol -> recipe.ingredients[symbol]?.let { slots[GRID[row][column]] = it } }
            }
            is ShapelessRecipeDefinition -> recipe.ingredients.take(9).forEachIndexed { index, ingredient ->
                slots[GRID[index / 3][index % 3]] = ingredient
            }
            is CookingRecipeDefinition -> slots[COOKING_SLOT] = recipe.ingredient
            is SmithingRecipeDefinition -> listOf(recipe.template, recipe.base, recipe.addition).forEachIndexed { index, ingredient ->
                ingredient?.let { slots[SMITHING_SLOTS[index]] = it }
            }
        }
        return slots
    }

    /** A cooking time in ticks as seconds ("10s", "2.5s"). */
    fun seconds(ticks: Int): String {
        val value = ticks / 20.0
        return if (value == Math.floor(value)) "${value.toLong()}s" else "${value}s"
    }
}
