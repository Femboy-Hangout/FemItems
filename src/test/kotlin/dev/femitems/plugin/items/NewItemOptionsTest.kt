package dev.femitems.plugin.items

import dev.femitems.plugin.ConfigParser
import dev.femitems.plugin.FirstKillStore
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.entity.EntityType
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import kotlin.random.Random
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** consume-effects, placeable, ability particle/sound, crossbow frames, first-kill drops (2.38.0). */
class NewItemOptionsTest {
    private fun loader(contents: Path) = ContentPackLoader(
        contents, enchantmentExists = { true }, attributeExists = { true },
        isFood = { it == Material.APPLE || it == Material.ENCHANTED_GOLDEN_APPLE },
        isBlock = { it == Material.PLAYER_HEAD || it == Material.STONE },
    )

    private fun pack(contents: Path, yaml: String, vararg textures: String) {
        val folder = contents.resolve("custom")
        Files.createDirectories(folder)
        Files.writeString(folder.resolve("items.yml"), yaml.trimIndent() + "\n")
        for (texture in textures) {
            val file = folder.resolve("textures").resolve("$texture.png")
            Files.createDirectories(file.parent)
            Files.write(file, "png:$texture".toByteArray())
        }
    }

    private fun item(contents: Path, key: String) = loader(contents).load().single().items.single { it.key == key }

    @Test
    fun `consume-effects are read for food and refused for anything else`(@TempDir contents: Path) {
        pack(
            contents,
            """
            items:
              radiant_apple:
                material: ENCHANTED_GOLDEN_APPLE
                texture: item/radiant_apple
                consume-effects:
                  absorption: { level: 5, duration: 120 }
                  regeneration: { level: 2, duration: 30 }
            """,
            "item/radiant_apple",
        )
        val apple = item(contents, "radiant_apple")
        assertEquals(
            listOf(
                ConsumeEffectSpec(NamespacedKey.minecraft("absorption"), 5, 120.0),
                ConsumeEffectSpec(NamespacedKey.minecraft("regeneration"), 2, 30.0),
            ),
            apple.consumeEffects,
        )
        assertNull(apple.copy(consumeEffects = null).consumeEffects)

        fun error(yaml: String): String {
            val root = Files.createTempDirectory(contents, "bad")
            pack(root, yaml, "item/x")
            return assertFailsWith<ContentPackException> { loader(root).load() }.message!!
        }
        assertContains(error("items:\n  x:\n    material: PAPER\n    texture: item/x\n    consume-effects: { speed: { level: 1, duration: 5 } }"), "only food")
        assertContains(error("items:\n  x:\n    material: APPLE\n    texture: item/x\n    consume-effects: { speed: { level: 11, duration: 5 } }"), "1 to 10")
        assertContains(error("items:\n  x:\n    material: APPLE\n    texture: item/x\n    consume-effects: { speed: { level: 1 } }"), "duration is required")
        assertContains(error("items:\n  x:\n    material: APPLE\n    texture: item/x\n    food-effects: {}"), "did you mean consume-effects")
    }

    @Test
    fun `placeable needs a model and a material that isn't a block`(@TempDir contents: Path) {
        pack(contents, "items:\n  trophy:\n    material: PAPER\n    texture: item/trophy\n    placeable: true\n  plain:\n    material: PAPER\n    texture: item/trophy\n", "item/trophy")
        assertTrue(item(contents, "trophy").placeable)
        assertFalse(item(contents, "plain").placeable)

        val block = Files.createTempDirectory(contents, "block")
        pack(block, "items:\n  x:\n    material: PLAYER_HEAD\n    texture: item/x\n    placeable: true\n", "item/x")
        assertContains(assertFailsWith<ContentPackException> { loader(block).load() }.message!!, "isn't a block")
        val noModel = Files.createTempDirectory(contents, "nomodel")
        pack(noModel, "items:\n  x:\n    material: PAPER\n    placeable: true\n")
        assertContains(assertFailsWith<ContentPackException> { loader(noModel).load() }.message!!, "needs a texture or model-file")
    }

    @Test
    fun `abilities take a particle and a sound`(@TempDir contents: Path) {
        pack(
            contents,
            "items:\n  blade:\n    material: IRON_SWORD\n    texture: item/blade\n" +
                "    ability: { type: effect, effect: strength, duration: 5, cooldown: 60, particle: wax_on, sound: entity.ravager.roar }\n",
            "item/blade",
        )
        val ability = item(contents, "blade").ability!!
        assertEquals("WAX_ON", ability.particle)
        assertEquals("entity.ravager.roar", ability.sound)
        assertEquals(60.0, ability.cooldownSeconds)
    }

    @Test
    fun `a crossbow with all five frames gets vanilla's loading and loaded looks`(@TempDir contents: Path) {
        val frames = ResourcePackBuilder.crossbowFrames("item/thornwhip")
        pack(contents, "items:\n  thornwhip:\n    material: CROSSBOW\n    texture: item/thornwhip\n", "item/thornwhip", *frames.toTypedArray())
        val files = ResourcePackBuilder.entries(loader(contents).load()).mapValues { String(it.value, StandardCharsets.UTF_8) }
        val definition = files.getValue("assets/custom/items/thornwhip.json")
        assertContains(definition, "\"property\":\"minecraft:crossbow/pull\"")
        assertContains(definition, """{"when":"arrow","model":{"type":"minecraft:model","model":"custom:item/thornwhip_arrow"}}""")
        assertContains(definition, """{"when":"rocket","model":{"type":"minecraft:model","model":"custom:item/thornwhip_firework"}}""")
        assertEquals(
            """{"parent":"minecraft:item/crossbow","textures":{"layer0":"custom:item/thornwhip_pulling_1"}}""",
            files["assets/custom/models/item/thornwhip_pulling_1.json"],
        )
        assertEquals("png:item/thornwhip_firework", files["assets/custom/textures/item/thornwhip_firework.png"])

        val partial = Files.createTempDirectory(contents, "partial")
        pack(partial, "items:\n  thornwhip:\n    material: CROSSBOW\n    texture: item/thornwhip\n", "item/thornwhip", "item/thornwhip_pulling_0")
        assertContains(assertFailsWith<ContentPackException> { loader(partial).load() }.message!!, "textures/item/thornwhip_arrow.png")
    }

    @Test
    fun `a spear gets its long in-hand look and a fishing rod its cast look`(@TempDir contents: Path) {
        pack(
            contents,
            "items:\n  glaive:\n    material: IRON_SPEAR\n    texture: item/glaive\n  rod:\n    material: FISHING_ROD\n    texture: item/rod\n",
            "item/glaive", "item/glaive_in_hand", "item/rod", "item/rod_cast",
        )
        val files = ResourcePackBuilder.entries(loader(contents).load()).mapValues { String(it.value, StandardCharsets.UTF_8) }
        val glaive = files.getValue("assets/custom/items/glaive.json")
        assertContains(glaive, """"cases":[{"when":["gui","ground","fixed","on_shelf"],"model":{"type":"minecraft:model","model":"custom:item/glaive"}}]""")
        assertContains(glaive, """"fallback":{"type":"minecraft:model","model":"custom:item/glaive_in_hand"}""")
        assertEquals(
            """{"parent":"minecraft:item/spear_in_hand","textures":{"layer0":"custom:item/glaive_in_hand"}}""",
            files["assets/custom/models/item/glaive_in_hand.json"],
        )
        assertContains(files.getValue("assets/custom/items/rod.json"), """"property":"minecraft:fishing_rod/cast"""")
        assertEquals("png:item/rod_cast", files["assets/custom/textures/item/rod_cast.png"])
    }

    @Test
    fun `a decoration faces the player, snapped to 45 degrees`() {
        assertEquals(0f, Decorations.facing(0f)) // looking south: yaw 0 turns the model's north face to the player
        assertEquals(180f, Decorations.facing(180f))
        assertEquals(45f, Decorations.facing(50f))
        assertEquals(270f, Decorations.facing(-90f))
    }

    @Test
    fun `first-kill-chance makes the first drop sure and then uses the normal chance`() {
        val yaml = YamlConfiguration()
        yaml.loadFromString(
            """
            mobs:
              champion:
                entity: ANY
                entity-tag: forsaken.champion
                drops:
                  - { item: custom:champion_trophy, chance: 0.1, first-kill-chance: 1.0 }
            recipes: {}
            """.trimIndent(),
        )
        val parsed = ConfigParser.parse(yaml, customItems = mapOf("custom:champion_trophy" to Material.PAPER))
        val drop = parsed.mobRules.single().drops.single()
        assertEquals(1.0, drop.firstKillChance)
        // A random that never rolls under 10%: only the first kill gives the trophy.
        val unlucky = object : Random() { override fun nextBits(bitCount: Int) = 0; override fun nextDouble() = 0.5 }
        val first = ConfigParser.rollDrops(parsed.mobRules, EntityType.ZOMBIE, null, unlucky, setOf("forsaken.champion")) { true }
        assertEquals(1, first.size)
        assertTrue(first.single().firstKill)
        assertTrue(ConfigParser.rollDrops(parsed.mobRules, EntityType.ZOMBIE, null, unlucky, setOf("forsaken.champion")) { false }.isEmpty())

        val bad = YamlConfiguration()
        bad.loadFromString("mobs:\n  z:\n    entity: ZOMBIE\n    drops:\n      - { material: DIRT, first-kill-chance: 1.0 }\nrecipes: {}\n")
        assertContains(assertFailsWith<IllegalArgumentException> { ConfigParser.parse(bad) }.message!!, "needs a custom item")
    }

    @Test
    fun `first kills are remembered per player and item across a save and load`(@TempDir dir: Path) {
        val file = dir.resolve("first-kills.yml")
        val player = UUID.randomUUID()
        val store = FirstKillStore(file)
        assertFalse(store.has(player, "custom:champion_trophy"))
        assertTrue(store.mark(player, "custom:champion_trophy"))
        assertFalse(store.mark(player, "custom:champion_trophy"))
        store.save()
        val reloaded = FirstKillStore(file).apply { load() }
        assertTrue(reloaded.has(player, "custom:champion_trophy"))
        assertFalse(reloaded.has(player, "custom:molten_warden_trophy"))
        assertFalse(reloaded.has(UUID.randomUUID(), "custom:champion_trophy"))
    }
}
