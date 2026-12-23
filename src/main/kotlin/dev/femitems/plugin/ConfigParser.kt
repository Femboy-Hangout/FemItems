package dev.femitems.plugin

import io.papermc.paper.registry.RegistryAccess
import io.papermc.paper.registry.RegistryKey
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.configuration.ConfigurationSection
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.entity.EntityType
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.Locale
import java.util.regex.Pattern
import kotlin.random.Random

object ConfigParser {
    private val LEGACY_COLOR_PATTERN: Pattern = Pattern.compile("(?i)[§&][0-9A-FK-ORX]")
    private val LINE_NUMBER_PATTERN: Pattern = Pattern.compile("(?i)\\bline\\s*:?\\s*(\\d+)")
    private val MATERIAL_ERROR_PATTERN: Pattern =
        Pattern.compile("Unknown (?:drop material|ingredient).*?:\\s*([A-Za-z0-9_:-]+)")
    private val ENCHANT_ERROR_PATTERN: Pattern =
        Pattern.compile("recipes\\.([A-Za-z0-9_-]+)\\.result\\.enchants\\.([^\\s]+)")
    private val PATH_ERROR_PATTERN: Pattern =
        Pattern.compile("(?:mobs|recipes|items|equipment|spawners)\\.(?!yml\\b)([A-Za-z0-9_-]+)(?:\\.([A-Za-z0-9_-]+))?")

    /**
     * @param customItems custom items (by `namespace:key`) that recipes and drops may reference, mapped to
     *   their base material; their stack limits come from [customStackSize].
     */
    fun parse(
        config: YamlConfiguration,
        maxStackSizeProvider: (Material) -> Int = { it.maxStackSize },
        enchantmentValidator: (NamespacedKey) -> Boolean = ::defaultEnchantmentExists,
        customItems: Map<String, Material> = emptyMap(),
        customStackSize: (String) -> Int = { 64 },
    ): ParsedConfig {
        val skipped = ArrayList<String>()
        val mobRules = readMobRules(config, customItems, enchantmentValidator, skipped)
        val recipes = readRecipes(config, maxStackSizeProvider, enchantmentValidator, customItems, customStackSize, skipped)
        val loadedIds = recipes.mapTo(HashSet(), RecipeDefinition::id)
        return ParsedConfig(mobRules = mobRules, recipes = recipes, displayOnlyRecipes = readDisplayOnlyRecipes(config).filterTo(HashSet(), loadedIds::contains), skipped = skipped, blockedLoot = readBlockedLoot(config), effectsAffectPlayers = readEffectsAffectPlayers(config), customItemsCountForAdvancements = readCustomItemsCountForAdvancements(config))
    }

    /**
     * The ids of recipes with `display-only: true`: shown in `/items` (and its "How to get" lines) but never
     * registered, because another plugin already makes that item with its own recipe.
     */
    fun readDisplayOnlyRecipes(config: YamlConfiguration): Set<String> {
        val section = config.getConfigurationSection("recipes") ?: return emptySet()
        val ids = LinkedHashSet<String>()
        for (id in section.getKeys(false)) {
            val recipe = section.getConfigurationSection(id) ?: continue
            if (!recipe.contains("display-only")) continue
            if (!recipe.isBoolean("display-only")) throw IllegalArgumentException("recipes.$id.display-only must be true or false")
            if (recipe.getBoolean("display-only")) ids += id
        }
        return ids
    }

    /**
     * `custom-items-count-for-advancements`: whether a custom item made from e.g. iron armour earns the vanilla
     * advancement for that item ("Suit Up"). Default false: only real vanilla items do.
     */
    fun readCustomItemsCountForAdvancements(config: YamlConfiguration): Boolean {
        val path = "custom-items-count-for-advancements"
        if (!config.contains(path)) return false
        if (!config.isBoolean(path)) throw IllegalArgumentException("$path must be true or false")
        return config.getBoolean(path)
    }

    /**
     * `item-effects.affect-players`: whether the potion effects, fire and shock damage from weapon `on-hit` and set
     * `when-hit` also land on players. Default false: they only hit mobs, so PvP stays vanilla.
     */
    fun readEffectsAffectPlayers(config: YamlConfiguration): Boolean {
        val path = "item-effects.affect-players"
        if (!config.contains(path)) return false
        if (!config.isBoolean(path)) throw IllegalArgumentException("$path must be true or false")
        return config.getBoolean(path)
    }

    /** `blocked-loot: [MUSIC_DISC_STAL, ...]`: vanilla items that never come out of vanilla loot. */
    fun readBlockedLoot(config: YamlConfiguration): Set<Material> {
        if (!config.contains("blocked-loot")) return emptySet()
        if (!config.isList("blocked-loot")) throw IllegalArgumentException("blocked-loot must be a list of item names, like [MUSIC_DISC_STAL]")
        return config.getStringList("blocked-loot").mapTo(LinkedHashSet()) { name ->
            val material = Material.matchMaterial(name.trim())
            if (material == null || isAirMaterial(material)) {
                throw IllegalArgumentException("Unknown item in blocked-loot: $name")
            }
            material
        }
    }

    /** Resolves a `namespace:key` custom item reference, or null when [name] is a vanilla material name. */
    private fun customItemId(name: String, customItems: Map<String, Material>, path: String): String? {
        val normalized = name.trim().lowercase(Locale.ROOT)
        if (':' !in normalized || normalized.startsWith("minecraft:")) return null
        if (normalized !in customItems) throw MissingCustomItemException("Unknown custom item in $path: $name")
        return normalized
    }

    private fun readIngredient(name: String, customItems: Map<String, Material>, path: String): Ingredient {
        customItemId(name, customItems, path)?.let { return Ingredient.Custom(it) }
        val material = Material.matchMaterial(name)
        if (material == null || isAirMaterial(material)) {
            throw IllegalArgumentException("Unknown ingredient in $path: $name")
        }
        return Ingredient.Vanilla(material)
    }

    fun readMobRules(
        config: YamlConfiguration,
        customItems: Map<String, Material> = emptyMap(),
        enchantmentValidator: (NamespacedKey) -> Boolean = ::defaultEnchantmentExists,
        /** Collects drops naming a custom item that doesn't exist (they are skipped); null = such a drop is an error. */
        skipped: MutableList<String>? = null,
    ): List<MobRule> {
        val mobs = config.getConfigurationSection("mobs") ?: return emptyList()
        val rules = ArrayList<MobRule>()

        for (id in mobs.getKeys(false)) {
            val section = mobs.getConfigurationSection(id) ?: continue
            val entityName = section.getString("entity", "").orEmpty().uppercase(Locale.ROOT)
            val type: EntityType? = if (entityName == "ANY") {
                null
            } else {
                try {
                    EntityType.valueOf(entityName)
                } catch (_: IllegalArgumentException) {
                    throw IllegalArgumentException("mobs.$id.entity is not a valid entity type (or ANY)")
                }
            }

            val nameContains = section.getString("name-contains", "").orEmpty()
            // No entity-tag: a rule for ordinary (vanilla) mobs of one type, with farm safeguards on by default.
            // entity-tag may also be a list (any of them), and a tag ending in * matches every tag starting with it.
            fun tagList(key: String): List<String> = when (val value = section.get(key)) {
                null -> emptyList()
                is List<*> -> value.mapNotNull { it?.toString()?.trim()?.takeIf(String::isNotEmpty) }
                else -> listOfNotNull(value.toString().trim().takeIf(String::isNotEmpty))
            }
            val entityTags = tagList("entity-tag")
            val excludeTags = tagList("exclude-tags")
            val entityTag = entityTags.firstOrNull()
            val vanilla = entityTag == null
            if (vanilla && type == null) {
                throw IllegalArgumentException("mobs.$id: a rule without entity-tag needs a specific entity type, not ANY")
            }
            fun flag(key: String, default: Boolean): Boolean = when (val value = section.get(key)) {
                null -> default
                is Boolean -> value
                else -> value.toString().toBooleanStrictOrNull() ?: throw IllegalArgumentException("mobs.$id.$key must be true or false")
            }
            val playerKillOnly = flag("player-kill-only", vanilla)
            val ignoreSpawners = flag("ignore-spawners", vanilla)
            val minPlayerDamage = doubleValue(section.get("min-player-damage"), if (vanilla) 0.5 else 0.0, "mobs.$id.min-player-damage")
            if (minPlayerDamage !in 0.0..1.0) throw IllegalArgumentException("mobs.$id.min-player-damage must be 0 to 1 (a share of the mob's health)")
            val maxPerHour = when (val value = section.get("max-per-hour")) {
                null -> if (vanilla) 20 else null
                else -> intValue(value, 0, "mobs.$id.max-per-hour").takeIf { it > 0 }
                    ?: throw IllegalArgumentException("mobs.$id.max-per-hour must be at least 1 (leave it out for no limit on tagged mobs)")
            }

            val drops = ArrayList<DropRule>()
            for (raw in section.getMapList("drops")) {
                try {
                    val customItem = raw["item"]?.toString()?.let { itemName ->
                        customItemId(itemName, customItems, "mobs.$id.drops")
                            ?: throw IllegalArgumentException("mobs.$id.drops.item must be a custom item id (namespace:key): $itemName")
                    }
                    val material = if (customItem != null) {
                        customItems.getValue(customItem)
                    } else {
                        val materialName = raw["material"].toString()
                        Material.matchMaterial(materialName)?.takeUnless(::isAirMaterial)
                            ?: throw IllegalArgumentException("Unknown drop material in mobs.$id: $materialName")
                    }
                    val min = intValue(raw["min"], 1, "mobs.$id.drops.min")
                    val max = intValue(raw["max"], min, "mobs.$id.drops.max")
                    val chance = doubleValue(raw["chance"], 1.0, "mobs.$id.drops.chance")
                    if (min < 1 || max < min || chance < 0.0 || chance > 1.0) {
                        throw IllegalArgumentException("Invalid count/chance in mobs.$id")
                    }
                    val firstKillChance = raw["first-kill-chance"]?.let { value ->
                        if (customItem == null) throw IllegalArgumentException("mobs.$id.drops.first-kill-chance needs a custom item (item: namespace:key)")
                        doubleValue(value, 1.0, "mobs.$id.drops.first-kill-chance").also {
                            if (it !in 0.0..1.0) throw IllegalArgumentException("mobs.$id.drops.first-kill-chance must be 0 to 1")
                        }
                    }
                    val customName = if (raw.containsKey("name") && raw["name"] != null) {
                        raw["name"].toString()
                    } else {
                        null
                    }
                    val randomEnchantment = when (val value = raw["random-enchantment"]) {
                        null -> false
                        is Boolean -> value
                        else -> value.toString().toBooleanStrictOrNull()
                            ?: throw IllegalArgumentException("mobs.$id.drops.random-enchantment must be true or false")
                    }
                    if (randomEnchantment && customItem != null) {
                        throw IllegalArgumentException("mobs.$id.drops.random-enchantment cannot be used with item")
                    }
                    if (randomEnchantment && material != Material.ENCHANTED_BOOK) {
                        throw IllegalArgumentException("mobs.$id.drops.random-enchantment requires material ENCHANTED_BOOK")
                    }
                    val enchants = when (val value = raw["enchants"]) {
                        null -> emptyMap()
                        is Map<*, *> -> readEnchants(value.entries.associate { it.key.toString() to it.value }, "mobs.$id.drops", enchantmentValidator)
                        else -> throw IllegalArgumentException("mobs.$id.drops.enchants must be a map like { sharpness: 4 }")
                    }
                    if (enchants.isNotEmpty() && randomEnchantment) {
                        throw IllegalArgumentException("mobs.$id.drops: use either enchants or random-enchantment, not both")
                    }
                    val potion = raw["potion"]?.toString()?.trim()?.uppercase(Locale.ROOT)?.takeIf(String::isNotEmpty)?.also { name ->
                        if (material != Material.POTION && material != Material.SPLASH_POTION && material != Material.LINGERING_POTION && material != Material.TIPPED_ARROW) {
                            throw IllegalArgumentException("mobs.$id.drops.potion needs a POTION, SPLASH_POTION, LINGERING_POTION or TIPPED_ARROW")
                        }
                        if (runCatching { org.bukkit.potion.PotionType.valueOf(name) }.isFailure) {
                            throw IllegalArgumentException("mobs.$id.drops.potion: unknown potion '$name' (e.g. healing, swiftness, fire_resistance)")
                        }
                    }
                    drops.add(DropRule(material, min, max, chance, customName, randomEnchantment, customItem, enchants, potion, firstKillChance))
                } catch (missing: MissingCustomItemException) {
                    skipped?.add("mobs.$id: a drop was skipped: ${missing.message}") ?: throw missing
                }
            }

            rules.add(MobRule(id, type, nameContains, entityTag, drops.toList(), playerKillOnly, ignoreSpawners, minPlayerDamage, maxPerHour,
                entityTags, excludeTags))
        }

        return rules.toList()
    }

    fun readRecipes(
        config: YamlConfiguration,
        maxStackSizeProvider: (Material) -> Int = { it.maxStackSize },
        enchantmentValidator: (NamespacedKey) -> Boolean = ::defaultEnchantmentExists,
        customItems: Map<String, Material> = emptyMap(),
        customStackSize: (String) -> Int = { 64 },
        /** Collects recipes naming a custom item that doesn't exist (they are skipped); null = such a recipe is an error. */
        skipped: MutableList<String>? = null,
    ): List<RecipeDefinition> {
        val section = config.getConfigurationSection("recipes") ?: return emptyList()
        val recipes = ArrayList<RecipeDefinition>()

        for (id in section.getKeys(false)) {
            try {
                val recipeSection = section.getConfigurationSection(id) ?: continue
                val result = readItem(
                    section = recipeSection.getConfigurationSection("result"),
                    path = "recipes.$id.result",
                    maxStackSizeProvider = maxStackSizeProvider,
                    enchantmentValidator = enchantmentValidator,
                    customItems = customItems,
                    customStackSize = customStackSize,
                )
                val type = recipeSection.getString("type", "shaped").orEmpty().lowercase(Locale.ROOT)

                when (type) {
                    "shaped" -> {
                        val shape = recipeSection.getStringList("shape")
                        if (shape.isEmpty() || shape.size > 3) {
                            throw IllegalArgumentException("recipes.$id.shape must have 1 to 3 rows")
                        }
                        val rowLength = shape.first().length
                        if (rowLength !in 1..3 || shape.any { it.length != rowLength }) {
                            throw IllegalArgumentException("recipes.$id.shape rows must all be 1 to 3 characters of equal length")
                        }
                        val ingredientsSection = recipeSection.getConfigurationSection("ingredients")
                            ?: throw IllegalArgumentException("recipes.$id.ingredients is required")
                        val ingredients = LinkedHashMap<Char, Ingredient>()
                        for (symbol in ingredientsSection.getKeys(false)) {
                            val materialName = ingredientsSection.getString(symbol, "").orEmpty()
                            val ingredient = readIngredient(materialName, customItems, "recipes.$id")
                            if (symbol.length != 1) {
                                throw IllegalArgumentException("Ingredient keys must be one character in recipes.$id")
                            }
                            ingredients[symbol[0]] = ingredient
                        }
                        for (row in shape) {
                            for (ch in row) {
                                if (ch != ' ' && !ingredients.containsKey(ch)) {
                                    throw IllegalArgumentException("recipes.$id.ingredients is missing symbol '$ch'")
                                }
                            }
                        }
                        for (symbol in ingredients.keys) {
                            if (shape.none { row -> row.contains(symbol) }) {
                                throw IllegalArgumentException("recipes.$id.ingredients symbol '$symbol' is not used in shape")
                            }
                        }
                        recipes.add(
                            ShapedRecipeDefinition(
                                id = id,
                                result = result,
                                shape = shape.toList(),
                                ingredients = ingredients.toMap(),
                            ),
                        )
                    }

                    "shapeless" -> {
                        val rawIngredients = recipeSection.getStringList("ingredients")
                        if (rawIngredients.isEmpty() || rawIngredients.size > 9) {
                            throw IllegalArgumentException("recipes.$id.ingredients must contain between 1 and 9 materials")
                        }
                        val ingredients = rawIngredients.map { materialName ->
                            readIngredient(materialName, customItems, "recipes.$id")
                        }
                        recipes.add(
                            ShapelessRecipeDefinition(
                                id = id,
                                result = result,
                                ingredients = ingredients,
                            ),
                        )
                    }

                    "smelting" -> {
                        val ingredientName = recipeSection.getString("ingredient")?.takeIf(String::isNotBlank)
                            ?: throw IllegalArgumentException("recipes.$id.ingredient is required")
                        val ingredient = readIngredient(ingredientName, customItems, "recipes.$id")
                        val machineNames = recipeSection.getStringList("machines").ifEmpty { listOf("furnace") }
                        val machines = machineNames.map { name ->
                            CookingMachine.entries.firstOrNull { it.configName == name.trim().lowercase(Locale.ROOT) }
                                ?: throw IllegalArgumentException("recipes.$id.machines: unknown machine '$name' (furnace, blast_furnace, smoker, campfire)")
                        }.distinct()
                        val experience = doubleValue(recipeSection.get("experience"), 0.0, "recipes.$id.experience")
                        val cookTime = intValue(recipeSection.get("cook-time"), 200, "recipes.$id.cook-time")
                        if (experience < 0 || cookTime < 1) {
                            throw IllegalArgumentException("recipes.$id needs experience >= 0 and cook-time >= 1")
                        }
                        recipes.add(CookingRecipeDefinition(id, result, ingredient, machines, experience.toFloat(), cookTime))
                    }

                    "smithing" -> {
                        fun slot(name: String): Ingredient? {
                            val value = recipeSection.getString(name)?.trim().orEmpty()
                            if (value.isEmpty() || value.equals("none", ignoreCase = true)) return null
                            return readIngredient(value, customItems, "recipes.$id.$name")
                        }
                        val base = slot("base") ?: throw IllegalArgumentException("recipes.$id.base is required (the item that gets upgraded)")
                        recipes.add(SmithingRecipeDefinition(id, result, slot("template"), base, slot("addition")))
                    }

                    else -> throw IllegalArgumentException("recipes.$id.type must be shaped, shapeless, smelting or smithing")
                }
            } catch (missing: MissingCustomItemException) {
                skipped?.add("recipes.$id skipped: ${missing.message}") ?: throw missing
            }
        }

        return recipes.toList()
    }

    fun readItem(
        section: ConfigurationSection?,
        path: String,
        maxStackSizeProvider: (Material) -> Int = { it.maxStackSize },
        enchantmentValidator: (NamespacedKey) -> Boolean = ::defaultEnchantmentExists,
        customItems: Map<String, Material> = emptyMap(),
        customStackSize: (String) -> Int = { 64 },
    ): ItemDefinition {
        if (section == null) {
            throw IllegalArgumentException("$path is required")
        }
        section.getString("item")?.let { itemName ->
            val customItem = customItemId(itemName, customItems, path)
                ?: throw IllegalArgumentException("$path.item must be a custom item id (namespace:key): $itemName")
            val amount = section.getInt("amount", 1)
            if (amount < 1 || amount > customStackSize(customItem)) {
                throw IllegalArgumentException("$path has an invalid amount for $customItem")
            }
            return ItemDefinition(material = customItems.getValue(customItem), amount = amount, customItem = customItem)
        }
        val materialName = section.getString("material", "").orEmpty()
        val material = Material.matchMaterial(materialName)
        val amount = section.getInt("amount", 1)
        if (material == null || isAirMaterial(material) || amount < 1 || amount > maxStackSizeProvider(material)) {
            throw IllegalArgumentException("$path has an invalid material or amount")
        }
        val name = section.getString("name")
        val lore = section.getStringList("lore")
        val unbreakable = section.getBoolean("unbreakable", false)
        val enchants = section.getConfigurationSection("enchants")
            ?.let { enchantments -> enchantments.getKeys(false).associateWith { enchantments.get(it) } }
            ?.let { readEnchants(it, path, enchantmentValidator) }
            .orEmpty()
        return ItemDefinition(
            material = material,
            amount = amount,
            name = name,
            lore = lore.toList(),
            unbreakable = unbreakable,
            enchants = enchants,
        )
    }

    /**
     * Enchantment names (`sharpness`, `minecraft:sharpness`) mapped to levels, as used by recipe results and
     * drops. Levels above the vanilla maximum are allowed; unknown enchantments and levels below 1 are errors.
     */
    private fun readEnchants(
        raw: Map<String, Any?>,
        path: String,
        enchantmentValidator: (NamespacedKey) -> Boolean,
    ): Map<NamespacedKey, Int> {
        val enchants = LinkedHashMap<NamespacedKey, Int>()
        for ((enchantName, value) in raw) {
            val level = intValue(value, 0, "$path.enchants.$enchantName")
            if (level < 1) {
                throw IllegalArgumentException("Enchant level must be at least 1 at $path.enchants.$enchantName")
            }
            val normalizedKey = enchantName.lowercase(Locale.ROOT)
            val enchantKey = if (normalizedKey.contains(":")) {
                NamespacedKey.fromString(normalizedKey)
            } else {
                try {
                    NamespacedKey.minecraft(normalizedKey)
                } catch (_: IllegalArgumentException) {
                    null
                }
            } ?: throw IllegalArgumentException("Invalid enchantment key at $path.enchants.$enchantName")
            if (!enchantmentValidator(enchantKey)) {
                throw IllegalArgumentException("Unknown enchantment at $path.enchants.$enchantName")
            }
            enchants[enchantKey] = level
        }
        return enchants.toMap()
    }

    private fun defaultEnchantmentExists(key: NamespacedKey): Boolean =
        RegistryAccess.registryAccess().getRegistry(RegistryKey.ENCHANTMENT).get(key) != null

    private fun isAirMaterial(material: Material): Boolean =
        material == Material.AIR || material == Material.CAVE_AIR || material == Material.VOID_AIR

    fun matchesRule(
        rule: MobRule,
        entityType: EntityType,
        customNamePlain: String?,
        scoreboardTags: Set<String> = emptySet(),
    ): Boolean {
        if (rule.type != null && entityType != rule.type) {
            return false
        }
        if (rule.entityTags.isNotEmpty() && rule.entityTags.none { hasTag(scoreboardTags, it) }) {
            return false
        }
        if (rule.excludeTags.any { hasTag(scoreboardTags, it) }) {
            return false
        }
        return matchesName(customNamePlain, rule.nameContains)
    }

    /** Whether [tags] has [pattern]: the exact tag, or for `prefix*` any tag starting with the prefix. */
    fun hasTag(tags: Set<String>, pattern: String): Boolean =
        if (pattern.endsWith("*")) pattern.dropLast(1).let { prefix -> tags.any { it.startsWith(prefix) } } else pattern in tags

    fun matchesName(actualCustomName: String?, expectedSubstring: String?): Boolean {
        if (expectedSubstring.isNullOrBlank()) {
            return true
        }
        if (actualCustomName == null) {
            return false
        }
        val cleanActual = stripLegacyColorCodes(actualCustomName).lowercase(Locale.ROOT)
        val cleanExpected = stripLegacyColorCodes(expectedSubstring).lowercase(Locale.ROOT)
        return cleanActual.contains(cleanExpected)
    }

    fun stripLegacyColorCodes(input: String): String =
        LEGACY_COLOR_PATTERN.matcher(input).replaceAll("")

    fun rollDrops(
        rules: List<MobRule>,
        entityType: EntityType,
        customNamePlain: String?,
        random: Random = Random.Default,
        scoreboardTags: Set<String> = emptySet(),
        /** Whether the player getting the drops has never had this drop's custom item from a first-kill roll. */
        isFirstKill: (DropRule) -> Boolean = { false },
    ): List<RolledDrop> {
        val rolled = ArrayList<RolledDrop>()
        for (rule in rules) {
            if (!matchesRule(rule, entityType, customNamePlain, scoreboardTags)) continue
            for (drop in rule.drops) {
                val firstKill = drop.firstKillChance != null && isFirstKill(drop)
                if (random.nextDouble() >= (if (firstKill) drop.firstKillChance!! else drop.chance)) continue
                val amount = random.nextInt(drop.min, drop.max + 1)
                rolled.add(
                    RolledDrop(
                        material = drop.material,
                        amount = amount,
                        name = drop.name,
                        randomEnchantment = drop.randomEnchantment,
                        customItem = drop.customItem,
                        enchants = drop.enchants,
                        potion = drop.potion,
                        firstKill = firstKill,
                    ),
                )
            }
        }
        return rolled
    }

    /**
     * Splits [amount] into stack sizes no larger than [maxStackSize], so oversized drop counts
     * (for example 100 arrows) become several valid stacks instead of one illegal stack.
     */
    fun splitIntoStacks(amount: Int, maxStackSize: Int): List<Int> {
        if (amount <= 0) return emptyList()
        val stackSize = maxStackSize.coerceAtLeast(1)
        val stacks = ArrayList<Int>((amount + stackSize - 1) / stackSize)
        var remaining = amount
        while (remaining > 0) {
            val next = minOf(remaining, stackSize)
            stacks.add(next)
            remaining -= next
        }
        return stacks
    }

    fun findErrorLine(exception: Throwable, configFile: File): Int {
        var cause: Throwable? = exception
        while (cause != null) {
            val matcher = LINE_NUMBER_PATTERN.matcher(cause.message.toString())
            if (matcher.find()) {
                return matcher.group(1).toInt()
            }
            cause = cause.cause
        }

        try {
            if (configFile.isFile) {
                val contents = Files.readString(configFile.toPath())
                val line = findSemanticErrorLine(exception.message, contents)
                if (line > 0) return line
            }
        } catch (_: IOException) {
            // Keep the parser's error even if the source file cannot be read again.
        }
        return -1
    }

    fun findSemanticErrorLine(message: String?, contents: String): Int {
        if (message == null) return -1
        val lines = contents.split(Regex("\\R"))

        val materialMatcher = MATERIAL_ERROR_PATTERN.matcher(message)
        if (materialMatcher.find()) {
            val needle = "material: ${materialMatcher.group(1)}"
            for (i in lines.indices) {
                if (lines[i].contains(needle)) return i + 1
            }
        }

        val enchantMatcher = ENCHANT_ERROR_PATTERN.matcher(message)
        if (enchantMatcher.find()) {
            val recipeId = enchantMatcher.group(1)
            val enchantKey = enchantMatcher.group(2)
            val recipeLine = Pattern.compile("^\\s*${Pattern.quote(recipeId)}:\\s*(?:#.*)?$")
            for (i in lines.indices) {
                if (recipeLine.matcher(lines[i]).matches()) {
                    val recipeIndent = leadingSpaces(lines[i])
                    for (j in (i + 1) until lines.size) {
                        if (lines[j].isNotBlank() && leadingSpaces(lines[j]) <= recipeIndent) break
                        if (lines[j].trim().startsWith("enchants:")) {
                            val enchantsIndent = leadingSpaces(lines[j])
                            for (k in (j + 1) until lines.size) {
                                if (lines[k].isNotBlank() && leadingSpaces(lines[k]) <= enchantsIndent) break
                                val trimmed = lines[k].trim()
                                if (trimmed.startsWith("$enchantKey:") ||
                                    trimmed.startsWith("\"$enchantKey\":") ||
                                    trimmed.startsWith("'$enchantKey':")
                                ) {
                                    return k + 1
                                }
                            }
                            return j + 1
                        }
                    }
                }
            }
        }

        val pathMatcher = PATH_ERROR_PATTERN.matcher(message)
        if (!pathMatcher.find()) return -1
        val section = pathMatcher.group(1)
        val field = pathMatcher.group(2)
        val sectionLine = Pattern.compile("^\\s*${Pattern.quote(section)}:\\s*(?:#.*)?$")

        for (i in lines.indices) {
            if (sectionLine.matcher(lines[i]).matches()) {
                val sectionIndent = leadingSpaces(lines[i])
                if (field == null) return i + 1
                for (j in (i + 1) until lines.size) {
                    if (lines[j].isNotBlank() && leadingSpaces(lines[j]) <= sectionIndent) break
                    if (lines[j].trim().startsWith("$field:")) return j + 1
                }
                return i + 1
            }
        }
        return -1
    }

    fun conciseError(exception: Throwable): String {
        val message = exception.message
        if (message.isNullOrBlank()) {
            return exception.javaClass.simpleName
        }
        return message.replace(Regex("\\s+"), " ").trim()
    }

    // Quoted numbers ("0.05") are accepted; anything non-numeric is an error instead of a silent fallback.
    private fun intValue(value: Any?, fallback: Int, path: String): Int = when (value) {
        null -> fallback
        is Int, is Long, is Short, is Byte -> (value as Number).toInt()
        is String -> value.trim().toIntOrNull()
            ?: throw IllegalArgumentException("$path must be a whole number, got '$value'")
        else -> throw IllegalArgumentException("$path must be a whole number, got '$value'")
    }

    private fun doubleValue(value: Any?, fallback: Double, path: String): Double = when (value) {
        null -> fallback
        is Number -> value.toDouble()
        is String -> value.trim().toDoubleOrNull()
            ?: throw IllegalArgumentException("$path must be a number, got '$value'")
        else -> throw IllegalArgumentException("$path must be a number, got '$value'")
    }

    private fun leadingSpaces(line: String): Int {
        var count = 0
        while (count < line.length && line[count] == ' ') count++
        return count
    }
}

/**
 * A drop or recipe names a custom item that isn't loaded (its content pack is missing, or the item was removed or
 * commented out). [ConfigParser.parse] skips just that drop/recipe instead of failing all of config.yml.
 */
class MissingCustomItemException(message: String) : IllegalArgumentException(message)
