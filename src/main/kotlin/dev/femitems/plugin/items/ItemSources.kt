package dev.femitems.plugin.items

import dev.femitems.plugin.MessageTexts
import dev.femitems.plugin.CookingMachine
import dev.femitems.plugin.CookingRecipeDefinition
import dev.femitems.plugin.Ingredient
import dev.femitems.plugin.MobRule
import dev.femitems.plugin.RecipeDefinition
import dev.femitems.plugin.ShapedRecipeDefinition
import dev.femitems.plugin.ShapelessRecipeDefinition
import dev.femitems.plugin.SmithingRecipeDefinition
import java.util.Locale

/**
 * "How to get" lines for the item browser, from config.yml's recipes and mob drops: e.g. "Crafting table",
 * "Smithing table: Netherite Sword + Platinum Ingot", "Furnace: smelt Stone Platinum Ore",
 * "Dropped by Molten Warden (12%)". Pure, so it is unit-tested without a server.
 */
object ItemSources {
    /** More mobs than this dropping one item are summed up ("and 5 more"). */
    const val MAX_LISTED_MOBS = 3

    /**
     * Custom item id -> its lines, recipes first, then drops. [nameOf] gives a custom item's plain display name
     * (null = not loaded; the raw id is shown then).
     */
    fun describe(
        recipes: List<RecipeDefinition>,
        mobRules: List<MobRule>,
        vouchers: Map<String, String> = emptyMap(),
        nameOf: (String) -> String?,
    ): Map<String, List<String>> {
        val lines = LinkedHashMap<String, MutableList<String>>()
        fun add(id: String, line: String) {
            val list = lines.getOrPut(id) { ArrayList() }
            if (line !in list) list += line
        }
        fun ingredient(ingredient: Ingredient): String = when (ingredient) {
            is Ingredient.Vanilla -> words(ingredient.material.name)
            is Ingredient.Custom -> nameOf(ingredient.id) ?: ingredient.id
        }
        for (recipe in recipes) {
            val id = recipe.result.customItem ?: continue
            when (recipe) {
                is ShapedRecipeDefinition, is ShapelessRecipeDefinition -> add(id, MessageTexts.words("menus.crafting-table"))
                is CookingRecipeDefinition -> add(id, MessageTexts.words("menus.source-smelt", "machines" to machines(recipe.machines), "ingredient" to ingredient(recipe.ingredient)))
                is SmithingRecipeDefinition -> {
                    val parts = listOfNotNull(recipe.template, recipe.base, recipe.addition).map(::ingredient)
                    add(id, MessageTexts.words("menus.source-smithing", "parts" to parts.joinToString(" + ")))
                }
            }
        }
        // Drops: one line per chance, listing the mobs (the same item often drops from several bosses at one rate).
        val drops = LinkedHashMap<String, LinkedHashMap<Double, MutableList<String>>>()
        for (rule in mobRules) {
            val mob = mobName(rule)
            for (drop in rule.drops) {
                val id = drop.customItem ?: continue
                val mobs = drops.getOrPut(id) { LinkedHashMap() }.getOrPut(drop.chance) { ArrayList() }
                if (mob !in mobs) mobs += mob
            }
        }
        for ((id, byChance) in drops) {
            for ((chance, mobs) in byChance) {
                val listed = mobs.take(MAX_LISTED_MOBS).joinToString(", ")
                val more = if (mobs.size > MAX_LISTED_MOBS) MessageTexts.words("menus.source-more", "count" to mobs.size - MAX_LISTED_MOBS) else ""
                add(id, MessageTexts.words("menus.source-drop", "mobs" to listed + more, "chance" to percent(chance)))
            }
        }
        // A skin: the voucher that unlocks it ([vouchers]: voucher id -> skin id), then how to get that voucher.
        for ((voucher, skin) in vouchers) {
            add(skin, MessageTexts.words("menus.source-voucher", "voucher" to (nameOf(voucher) ?: voucher)))
            lines[voucher].orEmpty().toList().forEach { add(skin, it) }
        }
        return lines
    }

    /** A tagged (custom) mob by its rule name ("molten_warden" -> "Molten Warden"), an ordinary one by type. */
    fun mobName(rule: MobRule): String = when {
        rule.entityTag != null -> words(rule.id)
        rule.type != null -> words(rule.type.name)
        else -> words(rule.id)
    }

    private fun machines(machines: List<CookingMachine>): String =
        machines.joinToString(" / ") { words(it.configName) }

    fun percent(chance: Double): String {
        val value = chance * 100
        return if (value == Math.floor(value)) "${value.toLong()}%" else "%.1f%%".format(Locale.ROOT, value)
    }

    private fun words(key: String): String =
        key.lowercase(Locale.ROOT).split('_').filter(String::isNotEmpty)
            .joinToString(" ") { part -> part.replaceFirstChar { it.titlecase(Locale.ROOT) } }
}
