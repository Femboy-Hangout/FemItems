package dev.femitems.plugin

import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.entity.EntityType

data class DropRule(
    val material: Material,
    val min: Int,
    val max: Int,
    val chance: Double,
    val name: String? = null,
    val randomEnchantment: Boolean = false,
    /** Custom item id (`namespace:key`) to drop instead of a plain [material] stack. */
    val customItem: String? = null,
    /** Fixed enchantments (stored enchantments for enchanted books); levels above the vanilla max are allowed. */
    val enchants: Map<NamespacedKey, Int> = emptyMap(),
    /** Potion contents for potions and tipped arrows (`potion: swiftness`), as the PotionType name. */
    val potion: String? = null,
    /**
     * `first-kill-chance`: the chance the first time a player gets this custom item from these mobs (e.g. 1.0 for a
     * sure boss trophy); after that [chance] applies. Null = always [chance].
     */
    val firstKillChance: Double? = null,
)

/**
 * A mob drop rule. With [entityTag] it targets a tagged custom mob (FemMobs); without one it targets every mob of
 * [type] that no tagged rule matched, and the farm safeguards below are on by default.
 */
data class MobRule(
    val id: String,
    val type: EntityType?,
    val nameContains: String,
    val entityTag: String?,
    val drops: List<DropRule>,
    /** Only when a player kills it. */
    val playerKillOnly: Boolean = false,
    /** Not for mobs from (trial) spawners. */
    val ignoreSpawners: Boolean = false,
    /** Share of the mob's max health that players must have dealt themselves (0 = off), against fall/void/cramming farms. */
    val minPlayerDamage: Double = 0.0,
    /** At most this many kills per player per hour give this rule's drops (null = no limit). */
    val maxPerHour: Int? = null,
    /**
     * Every tag `entity-tag` lists (a mob needs one of them); a tag ending in `*` matches any tag starting with the
     * rest. [entityTag] is the first.
     */
    val entityTags: List<String> = listOfNotNull(entityTag),
    /** `exclude-tags`: a mob with one of these (same `*` rule) never matches. */
    val excludeTags: List<String> = emptyList(),
)

data class ItemDefinition(
    val material: Material,
    val amount: Int,
    val name: String? = null,
    val lore: List<String> = emptyList(),
    val unbreakable: Boolean = false,
    val enchants: Map<NamespacedKey, Int> = emptyMap(),
    /** Custom item id (`namespace:key`); when set, the result is that custom item and [material] is its base. */
    val customItem: String? = null,
)

/** A recipe ingredient: a vanilla material, or an exact custom item. */
sealed interface Ingredient {
    data class Vanilla(val material: Material) : Ingredient
    data class Custom(val id: String) : Ingredient
}

/** Cooking stations a smelting recipe registers for. */
enum class CookingMachine(val configName: String, val keySuffix: String) {
    FURNACE("furnace", ""),
    BLAST_FURNACE("blast_furnace", "_blast_furnace"),
    SMOKER("smoker", "_smoker"),
    CAMPFIRE("campfire", "_campfire"),
}

sealed interface RecipeDefinition {
    val id: String
    val result: ItemDefinition
}

data class ShapedRecipeDefinition(
    override val id: String,
    override val result: ItemDefinition,
    val shape: List<String>,
    val ingredients: Map<Char, Ingredient>,
) : RecipeDefinition

data class ShapelessRecipeDefinition(
    override val id: String,
    override val result: ItemDefinition,
    val ingredients: List<Ingredient>,
) : RecipeDefinition

/** Furnace / blast furnace / smoker / campfire recipe; one server recipe is registered per machine. */
data class CookingRecipeDefinition(
    override val id: String,
    override val result: ItemDefinition,
    val ingredient: Ingredient,
    val machines: List<CookingMachine>,
    val experience: Float,
    val cookTime: Int,
) : RecipeDefinition

/**
 * Smithing table upgrade (like diamond -> netherite): [base] becomes the result and keeps its enchantments,
 * damage, trim and name. [template] / [addition] null = that slot stays empty.
 */
data class SmithingRecipeDefinition(
    override val id: String,
    override val result: ItemDefinition,
    val template: Ingredient?,
    val base: Ingredient,
    val addition: Ingredient?,
) : RecipeDefinition

data class ParsedConfig(
    val mobRules: List<MobRule>,
    val recipes: List<RecipeDefinition>,
    /** Ids of `display-only: true` recipes: in [recipes] for `/items`, but not registered with the server. */
    val displayOnlyRecipes: Set<String> = emptySet(),
    /** Drops and recipes left out because they name a custom item that isn't loaded. */
    val skipped: List<String> = emptyList(),
    /** `blocked-loot`: materials taken out of vanilla loot (creeper drops, structure chests, brushing). */
    val blockedLoot: Set<Material> = emptySet(),
    /** `item-effects.affect-players`: false = weapon `on-hit` and set `when-hit` effects only land on mobs. */
    val effectsAffectPlayers: Boolean = false,
    /** `custom-items-count-for-advancements`: false = custom items don't earn vanilla item advancements. */
    val customItemsCountForAdvancements: Boolean = false,
)

data class RolledDrop(
    val material: Material,
    val amount: Int,
    val name: String? = null,
    val randomEnchantment: Boolean = false,
    val customItem: String? = null,
    val enchants: Map<NamespacedKey, Int> = emptyMap(),
    val potion: String? = null,
    /** Rolled with the drop's first-kill chance: the receiver now has their first one. */
    val firstKill: Boolean = false,
)
