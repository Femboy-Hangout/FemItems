package dev.femitems.plugin

import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.entity.EntityType
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import kotlin.random.Random
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConfigParserTest {

    private val testMaxStackSize: (Material) -> Int = { material ->
        when (material) {
            Material.IRON_SWORD,
            Material.DIAMOND_SWORD,
            Material.BOW,
            Material.IRON_AXE,
            Material.DIAMOND_AXE,
            Material.SHIELD,
            Material.DIAMOND_PICKAXE,
            Material.IRON_BOOTS,
            Material.SADDLE,
            Material.ENCHANTED_BOOK,
            -> 1

            else -> 64
        }
    }

    private val knownEnchants: Set<NamespacedKey> = setOf(
        NamespacedKey.minecraft("power"),
        NamespacedKey.minecraft("fire_aspect"),
        NamespacedKey.minecraft("sharpness"),
        NamespacedKey.minecraft("unbreaking"),
        NamespacedKey.minecraft("efficiency"),
        NamespacedKey.minecraft("feather_falling"),
        NamespacedKey.minecraft("looting"),
    )

    private val testEnchantmentValidator: (NamespacedKey) -> Boolean = { it in knownEnchants }

    @Test
    fun `bundled default config parses cleanly`() {
        fun resource(name: String) = checkNotNull(javaClass.classLoader.getResourceAsStream(name)) {
            "Bundled $name should be present on test classpath"
        }.use { String(it.readAllBytes(), StandardCharsets.UTF_8) }
        val settingsText = resource("config.yml")
        val yaml = YamlConfiguration().apply { loadFromString(settingsText) }
        // config.yml holds only settings now; the drops and recipes are the bundled drops/ and recipes/ files.
        assertFalse(yaml.contains("mobs") || yaml.contains("recipes"), "config.yml has no content of its own")
        // Nothing is bundled any more; the example files in docs/examples/ (the SMP's content) must still parse.
        assertTrue(ContentFiles.ALL.all { it.bundled.isEmpty() }, "A fresh install gets no drops or recipes")
        val examples = mapOf(ContentFiles.DROPS to listOf("forsaken.yml", "vanilla.yml"), ContentFiles.RECIPES to listOf("gear.yml", "platinum.yml", "armor-sets.yml"))
        val contentTexts = examples.flatMap { (folder, files) -> files.map { file -> folder to resource("${folder.name}/$file") } }
        for ((folder, fileText) in contentTexts) {
            val file = YamlConfiguration().apply { loadFromString(fileText) }
            for (id in file.getKeys(false)) {
                assertFalse(yaml.contains("${folder.section}.$id"), "$id is in two bundled files")
                yaml.createSection("${folder.section}.$id", file.getConfigurationSection(id)!!.getValues(false))
            }
        }
        val text = settingsText + "\n" + contentTexts.joinToString("\n") { it.second }
        // The examples are the SMP's content: they name the custom: content pack's items.
        val activeLines = text.lines().filterNot { it.trimStart().startsWith("#") }.joinToString("\n")
        val customIds = Regex("""custom:[a-z0-9_]+""").findAll(activeLines).map { it.value }.toSet()
        assertTrue(customIds.isNotEmpty())

        // With the content pack installed, everything loads.
        val full = ConfigParser.parse(yaml, testMaxStackSize, testEnchantmentValidator, customItems = customIds.associateWith { Material.DIAMOND_SWORD })
        assertEquals(emptyList(), full.skipped)
        assertEquals(30, full.mobRules.size)
        assertEquals(
            listOf("soulpiercer_bow", "emberblade", "warlords_axe", "aegis_shield", "prospectors_pick", "cloudstep_boots", "wayfarers_saddle"),
            full.recipes.map(RecipeDefinition::id).take(7),
        )
        assertTrue(full.blockedLoot.isEmpty(), "A fresh install blocks no vanilla loot")
        assertFalse(full.effectsAffectPlayers, "The default config keeps item effects off players")
        val warden = full.mobRules.first { it.id == "molten_warden" }
        assertEquals(0.08, warden.drops.first { it.customItem == "custom:magmaforged_helmet" }.chance)
        assertEquals(0.15, warden.drops.first { it.customItem == "custom:molten_mace" }.chance)
        // Platinum: 4-6 nuggets at 50% from every Forsaken boss, never a whole ingot.
        val nuggets = warden.drops.first { it.customItem == "custom:platinum_nugget" }
        assertEquals(Triple(0.50, 4, 6), Triple(nuggets.chance, nuggets.min, nuggets.max))
        val reaperNuggets = full.mobRules.first { it.id == "hollow_reaper" }.drops.first { it.customItem == "custom:platinum_nugget" }
        assertEquals(Triple(0.50, 4, 6), Triple(reaperNuggets.chance, reaperNuggets.min, reaperNuggets.max))
        // The Dreadbound gives less platinum than the Forsaken bosses.
        val dreadNuggets = full.mobRules.first { it.id == "dreadbound" }.drops.first { it.customItem == "custom:platinum_nugget" }
        assertEquals(Triple(0.25, 2, 4), Triple(dreadNuggets.chance, dreadNuggets.min, dreadNuggets.max))
        assertTrue(full.mobRules.flatMap { it.drops }.none { it.customItem == "custom:platinum_ingot" })
        // Every boss drops its trophy: sure on a player's first kill, then 10%. The Champion's sword is the Greatsword.
        val championRule = full.mobRules.first { it.id == "champion" }
        val championTrophy = championRule.drops.first { it.customItem == "custom:champion_trophy" }
        assertEquals(0.10 to 1.0, championTrophy.chance to championTrophy.firstKillChance)
        assertEquals(0.15, championRule.drops.first { it.customItem == "custom:champion_greatsword" }.chance)
        assertTrue(championRule.drops.none { it.name?.contains("Champion's") == true }, "The old vanilla Champion's Blade/Trophy drops are gone")
        assertEquals(7, full.mobRules.count { rule -> rule.drops.any { it.firstKillChance != null } })
        val creeper = full.mobRules.first { it.id == "vanilla_creeper" }
        assertEquals(EntityType.CREEPER, creeper.type)
        assertTrue(creeper.drops.none { it.material == Material.MUSIC_DISC_STAL || it.material == Material.MUSIC_DISC_WARD })

        // A fresh install without the pack: the custom: drops and recipes are skipped, the rest still loads.
        val fresh = ConfigParser.parse(yaml, testMaxStackSize, testEnchantmentValidator)
        assertEquals(30, fresh.mobRules.size)
        assertTrue(fresh.skipped.isNotEmpty())
        assertTrue(fresh.mobRules.flatMap { it.drops }.none { it.customItem != null })

        val archer = full.mobRules.first { it.id == "archer" }
        assertEquals(EntityType.SKELETON, archer.type)
        assertEquals("Archer", archer.nameContains)
        assertEquals(8, archer.drops.size)

        val champion = full.mobRules.first { it.id == "champion" }
        assertNull(champion.type)
        assertEquals("Champion", champion.nameContains)
        assertEquals("custom:champion_trophy", champion.drops.first().customItem)

        val soulpiercer = full.recipes.first { it.id == "soulpiercer_bow" } as ShapedRecipeDefinition
        assertEquals("custom:soulpiercer", soulpiercer.result.customItem)
    }

    @Test
    fun `display-only recipes are parsed but listed apart so they are never registered`() {
        val yaml = YamlConfiguration().apply {
            loadFromString(
                """
                mobs: {}
                recipes:
                  shown:
                    type: shapeless
                    ingredients: [BOOK, BLAZE_POWDER]
                    result: { item: other:tome }
                    display-only: true
                  real:
                    type: shapeless
                    ingredients: [PAPER]
                    result: { material: STONE }
                    display-only: false
                  plain:
                    type: shapeless
                    ingredients: [DIRT]
                    result: { material: STONE }
                """.trimIndent(),
            )
        }
        val parsed = ConfigParser.parse(yaml, testMaxStackSize, testEnchantmentValidator, customItems = mapOf("other:tome" to Material.BOOK))
        assertEquals(listOf("shown", "real", "plain"), parsed.recipes.map { it.id }, "display-only recipes still load, for /items")
        assertEquals(setOf("shown"), parsed.displayOnlyRecipes)

        // A display-only recipe skipped for a missing item isn't listed either.
        val missing = ConfigParser.parse(yaml, testMaxStackSize, testEnchantmentValidator)
        assertEquals(emptySet(), missing.displayOnlyRecipes)

        val bad = YamlConfiguration().apply {
            loadFromString("recipes:\n  r:\n    type: shapeless\n    ingredients: [DIRT]\n    result: { material: STONE }\n    display-only: maybe\n")
        }
        val error = assertFailsWith<IllegalArgumentException> { ConfigParser.parse(bad, testMaxStackSize, testEnchantmentValidator) }
        assertEquals("recipes.r.display-only must be true or false", error.message)
    }

    @Test
    fun `shaped and shapeless recipes parse properly with metadata`() {
        val yaml = YamlConfiguration().apply {
            loadFromString(
                """
                mobs: {}
                recipes:
                  arena_blade:
                    type: shaped
                    shape:
                      - " I "
                      - " I "
                      - " S "
                    ingredients:
                      I: IRON_INGOT
                      S: STICK
                    result:
                      material: IRON_SWORD
                      amount: 1
                      name: "&6Arena Blade"
                      lore:
                        - "&7Forged in the arena."
                        - "&eHandles heavy blows."
                      unbreakable: true
                      enchants:
                        sharpness: 10
                        minecraft:unbreaking: 5
                  gem_mix:
                    type: shapeless
                    ingredients: [DIAMOND, EMERALD]
                    result:
                      material: ECHO_SHARD
                      amount: 2
                """.trimIndent(),
            )
        }

        val parsed = ConfigParser.parse(yaml, testMaxStackSize, testEnchantmentValidator)

        assertEquals(2, parsed.recipes.size)

        val shaped = parsed.recipes[0] as ShapedRecipeDefinition
        assertEquals("arena_blade", shaped.id)
        assertEquals(listOf(" I ", " I ", " S "), shaped.shape)
        assertEquals(mapOf('I' to Ingredient.Vanilla(Material.IRON_INGOT), 'S' to Ingredient.Vanilla(Material.STICK)), shaped.ingredients)
        assertEquals(Material.IRON_SWORD, shaped.result.material)
        assertEquals(1, shaped.result.amount)
        assertEquals("&6Arena Blade", shaped.result.name)
        assertEquals(listOf("&7Forged in the arena.", "&eHandles heavy blows."), shaped.result.lore)
        assertTrue(shaped.result.unbreakable)
        assertEquals(
            mapOf(
                NamespacedKey.minecraft("sharpness") to 10,
                NamespacedKey.minecraft("unbreaking") to 5,
            ),
            shaped.result.enchants,
        )

        val shapeless = parsed.recipes[1] as ShapelessRecipeDefinition
        assertEquals("gem_mix", shapeless.id)
        assertEquals(listOf(Ingredient.Vanilla(Material.DIAMOND), Ingredient.Vanilla(Material.EMERALD)), shapeless.ingredients)
        assertEquals(Material.ECHO_SHARD, shapeless.result.material)
        assertEquals(2, shapeless.result.amount)
        assertNull(shapeless.result.name)
        assertTrue(shapeless.result.lore.isEmpty())
        assertFalse(shapeless.result.unbreakable)
        assertTrue(shapeless.result.enchants.isEmpty())
    }

    @Test
    fun `rejects invalid enchantment levels, malformed keys, unknown enchants, and oversized shapeless recipes`() {
        val zeroLevel = YamlConfiguration().apply {
            loadFromString(
                """
                recipes:
                  bad_level:
                    type: shapeless
                    ingredients: [DIAMOND]
                    result:
                      material: DIAMOND_SWORD
                      enchants:
                        sharpness: 0
                """.trimIndent(),
            )
        }
        val zeroEx = assertThrows<IllegalArgumentException> {
            ConfigParser.parse(zeroLevel, testMaxStackSize, testEnchantmentValidator)
        }
        assertTrue(zeroEx.message.orEmpty().contains("Enchant level must be at least 1"))

        val invalidKey = YamlConfiguration().apply {
            loadFromString(
                """
                recipes:
                  bad_key:
                    type: shapeless
                    ingredients: [DIAMOND]
                    result:
                      material: DIAMOND_SWORD
                      enchants:
                        "bad key!": 1
                """.trimIndent(),
            )
        }
        val keyEx = assertThrows<IllegalArgumentException> {
            ConfigParser.parse(invalidKey, testMaxStackSize, testEnchantmentValidator)
        }
        assertTrue(keyEx.message.orEmpty().contains("Invalid enchantment key"))

        val unknownEnchant = YamlConfiguration().apply {
            loadFromString(
                """
                recipes:
                  unknown_enchant:
                    type: shapeless
                    ingredients: [DIAMOND]
                    result:
                      material: ENCHANTED_BOOK
                      enchants:
                        not_a_real_enchant: 2
                """.trimIndent(),
            )
        }
        val unknownEx = assertThrows<IllegalArgumentException> {
            ConfigParser.parse(unknownEnchant, testMaxStackSize, testEnchantmentValidator)
        }
        assertTrue(unknownEx.message.orEmpty().contains("Unknown enchantment"))

        val tooManyIngredients = YamlConfiguration().apply {
            loadFromString(
                """
                recipes:
                  too_many:
                    type: shapeless
                    ingredients: [STICK, STICK, STICK, STICK, STICK, STICK, STICK, STICK, STICK, STICK]
                    result:
                      material: DIAMOND
                """.trimIndent(),
            )
        }
        assertThrows<IllegalArgumentException> {
            ConfigParser.parse(tooManyIngredients, testMaxStackSize, testEnchantmentValidator)
        }
    }

    @Test
    fun `entity ANY requires an entity tag`() {
        val yaml = YamlConfiguration().apply {
            loadFromString(
                """
                mobs:
                  invalid_any:
                    entity: ANY
                    name-contains: "   "
                    drops:
                      - { material: DIAMOND, min: 1, max: 1, chance: 1.0 }
                """.trimIndent(),
            )
        }

        val ex = assertThrows<IllegalArgumentException> {
            ConfigParser.parse(yaml, testMaxStackSize, testEnchantmentValidator)
        }
        assertTrue(ex.message.orEmpty().contains("a rule without entity-tag needs a specific entity type"))
    }

    @Test
    fun `a rule without entity-tag covers ordinary mobs with farm safeguards on by default`() {
        val yaml = YamlConfiguration().apply {
            loadFromString(
                """
                mobs:
                  drowned:
                    entity: DROWNED
                    drops:
                      - { material: NAUTILUS_SHELL, chance: 0.03 }
                  rabbit:
                    entity: RABBIT
                    player-kill-only: false
                    ignore-spawners: false
                    min-player-damage: 0
                    max-per-hour: 5
                    drops:
                      - { material: RABBIT_FOOT, chance: 0.10 }
                  witch:
                    entity: WITCH
                    drops:
                      - { material: POTION, chance: 0.02, potion: swiftness }
                  tagged:
                    entity: ZOMBIE
                    entity-tag: forsaken.grunt
                    drops:
                      - { material: IRON_INGOT, chance: 1.0 }
                """.trimIndent(),
            )
        }
        val rules = ConfigParser.parse(yaml, testMaxStackSize, testEnchantmentValidator).mobRules.associateBy(MobRule::id)

        val drowned = rules.getValue("drowned")
        assertEquals(null, drowned.entityTag)
        assertEquals(true, drowned.playerKillOnly)
        assertEquals(true, drowned.ignoreSpawners)
        assertEquals(0.5, drowned.minPlayerDamage)
        assertEquals(20, drowned.maxPerHour)
        // An untagged rule matches any mob of its type, tagged or not.
        assertTrue(ConfigParser.matchesRule(drowned, EntityType.DROWNED, null, emptySet()))

        val rabbit = rules.getValue("rabbit")
        assertEquals(listOf(false, false), listOf(rabbit.playerKillOnly, rabbit.ignoreSpawners))
        assertEquals(0.0, rabbit.minPlayerDamage)
        assertEquals(5, rabbit.maxPerHour)

        assertEquals("SWIFTNESS", rules.getValue("witch").drops.single().potion)

        // Tagged rules keep their old behaviour: no safeguards unless asked for.
        val tagged = rules.getValue("tagged")
        assertEquals(listOf(false, false), listOf(tagged.playerKillOnly, tagged.ignoreSpawners))
        assertEquals(0.0, tagged.minPlayerDamage)
        assertEquals(null, tagged.maxPerHour)
    }

    @Test
    fun `bad farm safeguard and potion values are errors`() {
        fun error(rule: String): String {
            val yaml = YamlConfiguration().apply { loadFromString("mobs:\n  r:\n    entity: ZOMBIE\n$rule") }
            return assertThrows<IllegalArgumentException> { ConfigParser.parse(yaml, testMaxStackSize, testEnchantmentValidator) }.message.orEmpty()
        }
        assertTrue(error("    min-player-damage: 2\n    drops: []\n").contains("min-player-damage must be 0 to 1"))
        assertTrue(error("    max-per-hour: 0\n    drops: []\n").contains("max-per-hour must be at least 1"))
        assertTrue(error("    player-kill-only: maybe\n    drops: []\n").contains("player-kill-only must be true or false"))
        assertTrue(error("    drops:\n      - { material: DIAMOND, potion: swiftness }\n").contains("potion needs a POTION"))
        assertTrue(error("    drops:\n      - { material: POTION, potion: superspeed }\n").contains("unknown potion 'SUPERSPEED'"))
    }

    @Test
    fun `the hourly limiter allows max per player and rule, then frees up after an hour`() {
        var time = 0L
        val limiter = HourlyLimiter { time }
        val player = java.util.UUID.randomUUID()
        repeat(3) { assertTrue(limiter.tryTake(player, "enderman", 3)) }
        assertTrue(!limiter.tryTake(player, "enderman", 3))
        assertTrue(limiter.tryTake(player, "zombie", 3), "other rules count separately")
        assertTrue(limiter.tryTake(java.util.UUID.randomUUID(), "enderman", 3), "other players count separately")
        time += 60L * 60 * 1000
        assertTrue(limiter.tryTake(player, "enderman", 3), "an hour later the old kills no longer count")
    }

    @Test
    fun `the hourly limiter forgets players with nothing in the last hour`() {
        var time = 0L
        val limiter = HourlyLimiter { time }
        val players = List(50) { java.util.UUID.randomUUID() }
        for (player in players) {
            limiter.tryTake(player, "enderman", 3)
            limiter.tryTake(player, "zombie", 3)
        }
        assertEquals(100, limiter.size())
        time += 30L * 60 * 1000
        limiter.tryTake(players[0], "enderman", 3)
        limiter.prune()
        assertEquals(100, limiter.size(), "kills from the last hour are kept")
        time += 31L * 60 * 1000
        limiter.prune()
        assertEquals(1, limiter.size(), "only the entry with a kill in the last hour is left")
        assertTrue(limiter.tryTake(players[0], "enderman", 2), "that entry still counts: 1 of 2")
        assertTrue(!limiter.tryTake(players[0], "enderman", 2), "and is then at its limit")
        time += 61L * 60 * 1000
        limiter.prune()
        assertEquals(0, limiter.size())
    }

    @Test
    fun `rejects invalid drop chance and malformed shaped recipe`() {
        val badChance = YamlConfiguration().apply {
            loadFromString(
                """
                mobs:
                  bad:
                    entity: ZOMBIE
                    entity-tag: test.bad
                    drops:
                      - { material: COAL, min: 1, max: 2, chance: 1.5 }
                """.trimIndent(),
            )
        }
        assertThrows<IllegalArgumentException> {
            ConfigParser.parse(badChance, testMaxStackSize, testEnchantmentValidator)
        }

        val unevenShape = YamlConfiguration().apply {
            loadFromString(
                """
                recipes:
                  broken:
                    type: shaped
                    shape:
                      - "II"
                      - "S"
                    ingredients:
                      I: IRON_INGOT
                      S: STICK
                    result:
                      material: IRON_SWORD
                """.trimIndent(),
            )
        }
        assertThrows<IllegalArgumentException> {
            ConfigParser.parse(unevenShape, testMaxStackSize, testEnchantmentValidator)
        }

        val missingIngredientSymbol = YamlConfiguration().apply {
            loadFromString(
                """
                recipes:
                  missing_symbol:
                    type: shaped
                    shape:
                      - "IX"
                    ingredients:
                      I: IRON_INGOT
                    result:
                      material: IRON_SWORD
                """.trimIndent(),
            )
        }
        assertThrows<IllegalArgumentException> {
            ConfigParser.parse(missingIngredientSymbol, testMaxStackSize, testEnchantmentValidator)
        }
    }

    @Test
    fun `name matching is case-insensitive and strips legacy color codes`() {
        assertTrue(ConfigParser.matchesName("§6§lArena Champion", "champion"))
        assertTrue(ConfigParser.matchesName("&cDreadbound Knight", "DREADBOUND"))
        assertTrue(ConfigParser.matchesName("Anything", ""))
        assertTrue(ConfigParser.matchesName(null, ""))
        assertFalse(ConfigParser.matchesName(null, "Champion"))
        assertFalse(ConfigParser.matchesName("Skeleton Grunt", "Archer"))
    }

    @Test
    fun `rollDrops evaluates matching rules deterministically`() {
        val rules = listOf(
            MobRule(
                id = "boss",
                type = null,
                nameContains = "Champion",
                entityTag = "forsaken.champion",
                drops = listOf(
                    DropRule(Material.GOLD_INGOT, min = 3, max = 5, chance = 1.0, name = "&6Arena Gold"),
                    DropRule(Material.DIAMOND, min = 1, max = 1, chance = 0.0),
                ),
            ),
            MobRule(
                id = "skeleton_only",
                type = EntityType.SKELETON,
                nameContains = "",
                entityTag = "test.skeleton",
                drops = listOf(DropRule(Material.ARROW, min = 2, max = 2, chance = 1.0)),
            ),
        )

        val drops = ConfigParser.rollDrops(
            rules = rules,
            entityType = EntityType.ZOMBIE,
            customNamePlain = "§eFallen Champion",
            random = Random(42),
            scoreboardTags = setOf("forsaken.champion"),
        )

        assertEquals(1, drops.size)
        val drop = drops.single()
        assertEquals(Material.GOLD_INGOT, drop.material)
        assertTrue(drop.amount in 3..5)
        assertEquals("&6Arena Gold", drop.name)
    }

    @Test
    fun `parses and rolls random enchanted book drops`() {
        val yaml = YamlConfiguration().apply {
            loadFromString(
                """
                mobs:
                  dreadbound:
                    entity: ANY
                    entity-tag: forsaken.dreadbound
                    name-contains: Dreadbound
                    drops:
                      - { material: ENCHANTED_BOOK, min: 1, max: 1, chance: 1.0, random-enchantment: true }
                """.trimIndent(),
            )
        }

        val rule = ConfigParser.readMobRules(yaml).single()
        assertTrue(rule.drops.single().randomEnchantment)
        val rolled = ConfigParser.rollDrops(
            listOf(rule), EntityType.HUSK, "The Dreadbound", Random(4), setOf("forsaken.dreadbound"),
        ).single()
        assertEquals(Material.ENCHANTED_BOOK, rolled.material)
        assertTrue(rolled.randomEnchantment)
    }

    @Test
    fun `drops can carry fixed enchantments`() {
        val known = setOf("sharpness", "unbreaking", "looting", "mending")
        val validator = { key: NamespacedKey -> key.namespace == "minecraft" && key.key in known }
        fun rules(drops: String) = ConfigParser.readMobRules(
            YamlConfiguration().apply {
                loadFromString("mobs:\n  champion:\n    entity: ZOMBIE\n    entity-tag: forsaken.champion\n    drops:\n$drops")
            },
            enchantmentValidator = validator,
        )
        val rule = rules(
            """      - { material: DIAMOND_SWORD, min: 1, max: 1, chance: 1.0, name: "&6Champion's Blade", enchants: { sharpness: 4, unbreaking: "3", "minecraft:looting": 2 } }
      - { material: ENCHANTED_BOOK, chance: 1.0, enchants: { mending: 1 } }
      - { material: BONE, chance: 1.0 }
""",
        ).single()
        val expected = mapOf(NamespacedKey.minecraft("sharpness") to 4, NamespacedKey.minecraft("unbreaking") to 3, NamespacedKey.minecraft("looting") to 2)
        assertEquals(expected, rule.drops[0].enchants)
        assertEquals(mapOf(NamespacedKey.minecraft("mending") to 1), rule.drops[1].enchants)
        assertEquals(emptyMap(), rule.drops[2].enchants)
        val rolled = ConfigParser.rollDrops(listOf(rule), EntityType.ZOMBIE, null, Random(1), setOf("forsaken.champion"))
        assertEquals(expected, rolled.first { it.material == Material.DIAMOND_SWORD }.enchants, "rolled drops keep their enchantments")

        fun error(drop: String) = assertFailsWith<IllegalArgumentException> { rules("      - $drop\n") }.message!!
        assertContains(error("{ material: DIAMOND_SWORD, enchants: { sharpnes: 4 } }"), "Unknown enchantment at mobs.champion.drops.enchants.sharpnes")
        assertContains(error("{ material: DIAMOND_SWORD, enchants: { sharpness: 0 } }"), "Enchant level must be at least 1")
        assertContains(error("{ material: DIAMOND_SWORD, enchants: { sharpness: lots } }"), "must be a whole number")
        assertContains(error("{ material: DIAMOND_SWORD, enchants: sharpness }"), "enchants must be a map like { sharpness: 4 }")
        assertContains(error("{ material: ENCHANTED_BOOK, random-enchantment: true, enchants: { mending: 1 } }"), "either enchants or random-enchantment")
    }

    @Test
    fun `custom mob tag prevents renamed ordinary mobs from matching`() {
        val yaml = YamlConfiguration().apply {
            loadFromString(
                """
                mobs:
                  champion:
                    entity: ANY
                    entity-tag: forsaken.champion
                    name-contains: Champion
                    drops:
                      - { material: DIAMOND, chance: 1.0 }
                """.trimIndent(),
            )
        }
        val rule = ConfigParser.readMobRules(yaml).single()
        assertTrue(ConfigParser.matchesRule(rule, EntityType.WITHER_SKELETON, "The Forsaken Champion", setOf("forsaken.champion")))
        assertFalse(ConfigParser.matchesRule(rule, EntityType.WITHER_SKELETON, "The Forsaken Champion", emptySet()))
        assertFalse(ConfigParser.matchesRule(rule, EntityType.WOLF, "Champion", emptySet()))
    }

    @Test
    fun `random enchantment requires an enchanted book`() {
        val yaml = YamlConfiguration().apply {
            loadFromString(
                """
                mobs:
                  dreadbound:
                    entity: ANY
                    entity-tag: forsaken.dreadbound
                    name-contains: Dreadbound
                    drops:
                      - { material: BOOK, random-enchantment: true }
                """.trimIndent(),
            )
        }
        val error = assertThrows<IllegalArgumentException> { ConfigParser.readMobRules(yaml) }
        assertTrue(error.message.orEmpty().contains("requires material ENCHANTED_BOOK"))
    }

    @Test
    fun `semantic error line detection locates bad material, section fields, and invalid enchants`() {
        val contents = """
            mobs:
              archer:
                entity: SKELETON
                name-contains: "Archer"
                drops:
                  - { material: NOT_A_REAL_ITEM, min: 1, max: 2, chance: 0.5 }
            recipes:
              soulpiercer_bow:
                type: shapeless
                ingredients: [BOW]
                result:
                  material: BOW
                  enchants:
                    power: 2
                    not_real: 1
        """.trimIndent()

        val line = ConfigParser.findSemanticErrorLine(
            "Unknown drop material in mobs.archer: NOT_A_REAL_ITEM",
            contents,
        )
        assertEquals(6, line)

        val fieldLine = ConfigParser.findSemanticErrorLine(
            "mobs.archer.entity is not a valid entity type (or ANY)",
            contents,
        )
        assertEquals(3, fieldLine)

        val enchantLine = ConfigParser.findSemanticErrorLine(
            "Unknown enchantment at recipes.soulpiercer_bow.result.enchants.not_real",
            contents,
        )
        assertEquals(15, enchantLine)

        assertNotNull(ConfigParser.conciseError(IllegalArgumentException("  spaced \n error  ")))
        assertEquals("spaced error", ConfigParser.conciseError(IllegalArgumentException("  spaced \n error  ")))
    }

    @Test
    fun `rejects shaped ingredient symbols that never appear in the shape`() {
        val unusedSymbol = YamlConfiguration().apply {
            loadFromString(
                """
                recipes:
                  unused_symbol:
                    type: shaped
                    shape:
                      - "I"
                    ingredients:
                      I: IRON_INGOT
                      X: DIAMOND
                    result:
                      material: IRON_SWORD
                """.trimIndent(),
            )
        }
        val error = assertThrows<IllegalArgumentException> {
            ConfigParser.parse(unusedSymbol, testMaxStackSize, testEnchantmentValidator)
        }
        assertTrue(error.message!!.contains("'X' is not used in shape"), error.message)
    }

    @Test
    fun `quoted numeric drop values are parsed instead of silently ignored`() {
        val quoted = YamlConfiguration().apply {
            loadFromString(
                """
                mobs:
                  quoted:
                    entity: ZOMBIE
                    entity-tag: test.quoted
                    drops:
                      - { material: COAL, min: "2", max: "4", chance: "0.05" }
                """.trimIndent(),
            )
        }
        val drop = ConfigParser.parse(quoted, testMaxStackSize, testEnchantmentValidator).mobRules.single().drops.single()
        assertEquals(2, drop.min)
        assertEquals(4, drop.max)
        assertEquals(0.05, drop.chance)

        val garbage = YamlConfiguration().apply {
            loadFromString(
                """
                mobs:
                  garbage:
                    entity: ZOMBIE
                    entity-tag: test.garbage
                    drops:
                      - { material: COAL, min: 1, max: 1, chance: "often" }
                """.trimIndent(),
            )
        }
        val error = assertThrows<IllegalArgumentException> {
            ConfigParser.parse(garbage, testMaxStackSize, testEnchantmentValidator)
        }
        assertTrue(error.message!!.contains("mobs.garbage.drops.chance must be a number"), error.message)
    }

    @Test
    fun `splitIntoStacks never exceeds the max stack size`() {
        assertEquals(listOf(64, 36), ConfigParser.splitIntoStacks(100, 64))
        assertEquals(listOf(1, 1, 1), ConfigParser.splitIntoStacks(3, 1))
        assertEquals(listOf(16), ConfigParser.splitIntoStacks(16, 16))
        assertEquals(emptyList(), ConfigParser.splitIntoStacks(0, 64))
        assertEquals(listOf(1, 1), ConfigParser.splitIntoStacks(2, 0))
    }

    @Test
    fun `blocked-loot lists vanilla items and rejects unknown names`() {
        val config = YamlConfiguration().apply { loadFromString("blocked-loot: [MUSIC_DISC_STAL, minecraft:music_disc_ward]\n") }
        assertEquals(setOf(Material.MUSIC_DISC_STAL, Material.MUSIC_DISC_WARD), ConfigParser.parse(config).blockedLoot)
        assertEquals(emptySet(), ConfigParser.parse(YamlConfiguration()).blockedLoot)
        val bad = YamlConfiguration().apply { loadFromString("blocked-loot: [MUSIC_DISC_NOPE]\n") }
        assertContains(assertFailsWith<IllegalArgumentException> { ConfigParser.parse(bad, testMaxStackSize, testEnchantmentValidator) }.message.orEmpty(), "MUSIC_DISC_NOPE")
        val notList = YamlConfiguration().apply { loadFromString("blocked-loot: MUSIC_DISC_STAL\n") }
        assertFailsWith<IllegalArgumentException> { ConfigParser.parse(notList) }
    }

    @Test
    fun `item-effects affect-players defaults to off and must be true or false`() {
        assertFalse(ConfigParser.parse(YamlConfiguration()).effectsAffectPlayers)
        val on = YamlConfiguration().apply { loadFromString("item-effects:\n  affect-players: true\n") }
        assertTrue(ConfigParser.parse(on).effectsAffectPlayers)
        val off = YamlConfiguration().apply { loadFromString("item-effects:\n  affect-players: false\n") }
        assertFalse(ConfigParser.parse(off).effectsAffectPlayers)
        val bad = YamlConfiguration().apply { loadFromString("item-effects:\n  affect-players: sometimes\n") }
        assertContains(assertFailsWith<IllegalArgumentException> { ConfigParser.parse(bad, testMaxStackSize, testEnchantmentValidator) }.message.orEmpty(), "true or false")
        // Mobs always get hit effects; players only with the setting on.
        assertTrue(dev.femitems.plugin.items.effectLands(isPlayer = false, affectPlayers = false))
        assertFalse(dev.femitems.plugin.items.effectLands(isPlayer = true, affectPlayers = false))
        assertTrue(dev.femitems.plugin.items.effectLands(isPlayer = true, affectPlayers = true))
    }

    @Test
    fun `entity-tag takes a list with wildcards, and exclude-tags keeps mobs out`() {
        // The Mystery Disc example (docs/examples/jukebox/mystery-discs): fragments from every FemMobs mob.
        fun text(name: String) = checkNotNull(javaClass.classLoader.getResourceAsStream("jukebox/mystery-discs/$name")).reader().readText()
        fun indented(t: String) = t.lines().joinToString("\n") { "  $it" }
        val yaml = YamlConfiguration().apply {
            loadFromString("mobs:\n" + indented(text("drops.yml")) + "\nrecipes:\n" + indented(text("recipes.yml")))
        }
        val parsed = ConfigParser.parse(yaml, testMaxStackSize, testEnchantmentValidator,
            customItems = mapOf("custom:disc_fragment" to Material.PAPER, "custom:mystery_disc" to Material.PAPER))
        val rule = parsed.mobRules.single()
        assertEquals(listOf("femmobs.profile.*", "femmobs.structure", "femmobs.instance"), rule.entityTags)
        assertEquals("femmobs.profile.*", rule.entityTag)
        assertEquals(listOf("femmobs.simulation", "femmobs.npc", "femmobs.trader", "femmobs.body"), rule.excludeTags)
        assertEquals(Triple(true, 0.25, 5), Triple(rule.playerKillOnly, rule.minPlayerDamage, rule.maxPerHour))
        assertEquals("custom:disc_fragment", rule.drops.single().customItem)
        assertEquals(listOf("mystery_disc"), parsed.recipes.map { it.id })

        fun matches(vararg tags: String) = ConfigParser.matchesRule(rule, EntityType.ZOMBIE, null, tags.toSet())
        assertTrue(matches("femmobs.profile.grunt", "forsaken.grunt"))
        assertTrue(matches("femmobs.structure", "femmobs.structure.woodland_mansion"))
        assertTrue(matches("femmobs.instance"))
        assertFalse(matches("forsaken.grunt"), "the prefix must match from the start")
        assertFalse(matches("femmobs.profilex"))
        assertFalse(matches("femmobs.profile.grunt", "femmobs.simulation"), "balance-test mobs are excluded")
        assertFalse(matches("femmobs.npc", "femmobs.profile.guide"))
        assertFalse(matches(), "untagged vanilla mobs never match")

        // A single tag still works as before, and exclude-tags also take wildcards.
        val single = YamlConfiguration().apply {
            loadFromString("mobs:\n  r:\n    entity: ANY\n    entity-tag: forsaken.grunt\n    exclude-tags: femmobs.event.*\n    drops:\n      - { material: STONE, chance: 1 }\n")
        }
        val one = ConfigParser.parse(single, testMaxStackSize, testEnchantmentValidator).mobRules.single()
        assertEquals(listOf("forsaken.grunt"), one.entityTags)
        assertTrue(ConfigParser.matchesRule(one, EntityType.ZOMBIE, null, setOf("forsaken.grunt")))
        assertFalse(ConfigParser.matchesRule(one, EntityType.ZOMBIE, null, setOf("forsaken.grunt", "femmobs.event.grunt_invasion")))
    }
}
