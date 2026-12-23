package dev.femitems.plugin.items

import dev.femitems.plugin.ConfigParser
import dev.femitems.plugin.CookingMachine
import dev.femitems.plugin.CookingRecipeDefinition
import dev.femitems.plugin.Ingredient
import dev.femitems.plugin.Messages
import dev.femitems.plugin.ShapedRecipeDefinition
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.configuration.file.YamlConfiguration
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayInputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipInputStream
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CustomItemsTest {
    private val knownAttributes = setOf("armor", "armor_toughness", "attack_damage", "attack_speed", "movement_speed", "max_health")
    private val knownEnchants = setOf("sharpness", "unbreaking")

    private fun loader(contents: Path) = ContentPackLoader(
        contents,
        enchantmentExists = { it.namespace == "minecraft" && it.key in knownEnchants },
        attributeExists = { it.namespace == "minecraft" && it.key in knownAttributes },
    )

    /** Writes a content pack folder with the given items.yml and (fake) texture files. */
    private fun pack(contents: Path, namespace: String, yaml: String, vararg textures: String): Path {
        val folder = contents.resolve(namespace)
        Files.createDirectories(folder)
        Files.writeString(folder.resolve("items.yml"), yaml.trimIndent() + "\n")
        for (texture in textures) {
            val file = folder.resolve("textures").resolve("$texture.png")
            Files.createDirectories(file.parent)
            Files.write(file, "png:$texture".toByteArray())
        }
        return folder
    }

    private val platinumYaml = """
        equipment:
          platinum:
            layer-1: armor/platinum_layer_1
            layer-2: armor/platinum_layer_2
        items:
          platinum_ingot:
            name: "Platinum Ingot"
            material: PAPER
            texture: item/platinum_ingot
          platinum_sword:
            name: "&fPlatinum Sword"
            lore: ["&7Shiny"]
            material: DIAMOND_SWORD
            texture: item/platinum_sword.png
            max-durability: 1800
            enchants: { sharpness: 2 }
          platinum_helmet:
            material: DIAMOND_HELMET
            texture: item/platinum_helmet
            max-durability: 468
            equipment: platinum
            attributes:
              armor: 3
              armor_toughness: "3.5"
    """

    private fun platinum(contents: Path) = pack(
        contents, "blossom_studios", platinumYaml,
        "item/platinum_ingot", "item/platinum_sword", "item/platinum_helmet", "armor/platinum_layer_1", "armor/platinum_layer_2",
    )

    // ------------------------------------------------------------------ content packs

    @Test
    fun `content packs load items, models, durability, attributes, and armour equipment`(@TempDir contents: Path) {
        platinum(contents)
        val packs = loader(contents).load()
        assertEquals(1, packs.size)
        val pack = packs.single()
        assertEquals("blossom_studios", pack.namespace)
        val items = pack.items.associateBy(CustomItemDefinition::key)

        val ingot = items.getValue("platinum_ingot")
        assertEquals("blossom_studios:platinum_ingot", ingot.id)
        assertEquals(Material.PAPER, ingot.material)
        assertEquals(ContentPackLoader.GENERATED, ingot.modelParent)
        assertNull(ingot.armorSlot)

        val sword = items.getValue("platinum_sword")
        assertEquals(ContentPackLoader.HANDHELD, sword.modelParent, "weapons are held like tools")
        assertEquals("item/platinum_sword", sword.texture, ".png is stripped")
        assertEquals(1800, sword.maxDurability)
        assertEquals(mapOf(NamespacedKey.minecraft("sharpness") to 2), sword.enchants)
        assertEquals(listOf("&7Shiny"), sword.lore)

        val helmet = items.getValue("platinum_helmet")
        assertEquals(ArmorSlot.HEAD, helmet.armorSlot, "slot comes from the armour material")
        assertEquals("blossom_studios:platinum", helmet.equipment)
        assertEquals(
            listOf(AttributeSpec(NamespacedKey.minecraft("armor"), 3.0), AttributeSpec(NamespacedKey.minecraft("armor_toughness"), 3.5)),
            helmet.attributes,
        )
        assertEquals(EquipmentDefinition("blossom_studios", "platinum", "armor/platinum_layer_1", "armor/platinum_layer_2"), pack.equipment.single())
    }

    @Test
    fun `headline stats and detailed attributes are read`(@TempDir contents: Path) {
        pack(
            contents, "ns",
            """
            items:
              blade:
                material: DIAMOND_SWORD
                texture: t
                attack-damage: 12
                attack-speed: "1.8"
                attributes:
                  movement_speed: { amount: 0.1, operation: multiply_base, slot: any }
                  max_health: 4
              cap:
                material: DIAMOND_HELMET
                texture: t
                armor: 5
                armor-toughness: 2.5
                knockback-resistance: 0.1
            """,
            "t",
        )
        val items = loader(contents).load().single().items.associateBy(CustomItemDefinition::key)
        val blade = items.getValue("blade")
        assertEquals(mapOf(ItemStat.ATTACK_DAMAGE to 12.0, ItemStat.ATTACK_SPEED to 1.8), blade.stats)
        assertEquals(11.0, ItemStat.ATTACK_DAMAGE.modifierAmount(12.0), "the player's base 1 damage is part of the shown total")
        assertEquals(-2.2, ItemStat.ATTACK_SPEED.modifierAmount(1.8), 1e-9)
        assertEquals(
            listOf(
                AttributeSpec(NamespacedKey.minecraft("movement_speed"), 0.1, ModifierOperation.MULTIPLY_BASE, "any"),
                AttributeSpec(NamespacedKey.minecraft("max_health"), 4.0),
            ),
            blade.attributes,
        )
        assertEquals(
            mapOf(ItemStat.ARMOR to 5.0, ItemStat.ARMOR_TOUGHNESS to 2.5, ItemStat.KNOCKBACK_RESISTANCE to 0.1),
            items.getValue("cap").stats,
        )
        assertTrue(items.getValue("cap").attributes.isEmpty())
    }

    @Test
    fun `stat and attribute mistakes are reported with a hint`(@TempDir root: Path) {
        fun error(body: String): String {
            val contents = root.resolve("c-${System.nanoTime()}")
            pack(contents, "ns", "items:\n  a:\n    material: DIAMOND_SWORD\n    texture: t\n$body", "t")
            return assertFailsWith<ContentPackException> { loader(contents).load() }.message!!
        }
        assertContains(error("    damage: 10\n"), "items.a.damage: unknown option (did you mean attack-damage?)")
        assertContains(error("    sharpness: 2\n"), "unknown option (options: name, lore, material")
        assertContains(error("    attack-damage: lots\n"), "attack-damage must be a number")
        assertContains(error("    attack-damage: -1\n"), "attack-damage must be 0 to 2048")
        assertContains(error("    attack-speed: 0\n"), "attack-speed must be 0.01 to 1024")
        assertContains(error("    knockback-resistance: 2\n"), "knockback-resistance must be 0 to 1")
        assertContains(error("    attributes:\n      armor: { amount: 1, operation: times }\n"), "operation must be add, multiply_base or multiply_total")
        assertContains(error("    attributes:\n      armor: { amount: 1, slot: pocket }\n"), "slot must be one of mainhand")
        assertContains(error("    attributes:\n      armor: { value: 1 }\n"), "attributes.armor.value: unknown option")
        assertContains(error("    attributes:\n      armor: { operation: add }\n"), "attributes.armor.amount must be a number")
    }

    @Test
    fun `no contents folder means no custom items`(@TempDir root: Path) {
        assertEquals(emptyList(), loader(root.resolve("contents")).load())
    }

    @Test
    fun `content pack errors name the file and the problem`(@TempDir root: Path) {
        fun error(namespace: String, yaml: String, vararg textures: String): String {
            val contents = root.resolve("c-${System.nanoTime()}")
            pack(contents, namespace, yaml, *textures)
            return assertFailsWith<ContentPackException> { loader(contents).load() }.message!!
        }
        assertContains(error("ns", "items:\n  a:\n    material: PAPER\n    texture: item/missing\n"), "textures/item/missing.png not found")
        assertContains(error("ns", "items:\n  a:\n    material: NOT_REAL\n    texture: t\n", "t"), "unknown item material 'NOT_REAL'")
        assertContains(error("ns", "items:\n  a:\n    material: PAPER\n    texture: t\n    attributes: { speediness: 1 }\n", "t"), "unknown attribute")
        assertContains(error("ns", "items:\n  a:\n    material: PAPER\n    texture: t\n    enchants: { nope: 1 }\n", "t"), "unknown enchantment")
        assertContains(error("ns", "items:\n  a:\n    material: DIAMOND_HELMET\n    texture: t\n    equipment: ghost\n", "t"), "equipment 'ns:ghost' is not defined")
        assertContains(error("ns", "items:\n  a:\n    material: PAPER\n    texture: t\n    equipment: x\n", "t"), "equipment needs an armour material")
        assertContains(error("ns", "items:\n  a:\n    material: PAPER\n    texture: t\n    max-durability: 10\n    max-stack-size: 16\n", "t"), "cannot stack")
        assertContains(error("ns", "items:\n  a:\n    material: PAPER\n    texture: ../../secret\n"), "invalid texture path")
        assertContains(error("Bad Name", "items: {}\n"), "lowercase namespace")
        assertContains(error("minecraft", "items: {}\n"), "not 'minecraft'")
        val brokenYaml = root.resolve("broken-yaml")
        pack(brokenYaml, "ns", "items:\n  a: [\n")
        assertEquals("items.yml", assertFailsWith<ContentPackException> { loader(brokenYaml).load() }.file.name)
    }

    @Test
    fun `texture paths are normalised and cannot escape the pack`() {
        assertEquals("item/sword", ContentPackLoader.texturePath("item\\Sword.png"))
        assertEquals("a/b", ContentPackLoader.texturePath("/a/b/"))
        assertFailsWith<IllegalArgumentException> { ContentPackLoader.texturePath("item/../../x") }
        assertFailsWith<IllegalArgumentException> { ContentPackLoader.texturePath("has space") }
    }

    // ------------------------------------------------------------------ resource pack

    @Test
    fun `resource pack contains item definitions, models, textures, and equipment`(@TempDir contents: Path) {
        platinum(contents)
        pack(contents, "weapons_pack_free", "items:\n  cosmic_sword:\n    material: DIAMOND_SWORD\n    texture: cosmic_sword\n", "cosmic_sword")
        val files = ResourcePackBuilder.entries(loader(contents).load()).mapValues { String(it.value, StandardCharsets.UTF_8) }

        assertContains(files.getValue("pack.mcmeta"), "\"pack_format\":97")
        assertEquals(
            """{"model":{"type":"minecraft:model","model":"blossom_studios:item/platinum_sword"}}""",
            files["assets/blossom_studios/items/platinum_sword.json"],
        )
        assertEquals(
            """{"parent":"minecraft:item/handheld","textures":{"layer0":"blossom_studios:item/platinum_sword"}}""",
            files["assets/blossom_studios/models/item/platinum_sword.json"],
        )
        assertEquals("png:item/platinum_sword", files["assets/blossom_studios/textures/item/platinum_sword.png"])
        // Textures outside item/ are moved under item/ so they are stitched into the item atlas.
        assertEquals("png:cosmic_sword", files["assets/weapons_pack_free/textures/item/cosmic_sword.png"])
        assertContains(files.getValue("assets/weapons_pack_free/models/item/cosmic_sword.json"), "\"weapons_pack_free:item/cosmic_sword\"")
        assertEquals(
            """{"layers":{"humanoid":[{"texture":"blossom_studios:platinum"}],"humanoid_leggings":[{"texture":"blossom_studios:platinum"}]}}""",
            files["assets/blossom_studios/equipment/platinum.json"],
        )
        assertEquals("png:armor/platinum_layer_1", files["assets/blossom_studios/textures/entity/equipment/humanoid/platinum.png"])
        assertEquals("png:armor/platinum_layer_2", files["assets/blossom_studios/textures/entity/equipment/humanoid_leggings/platinum.png"])
    }

    @Test
    fun `bows with draw frames get vanilla's pulling models, without them a flat icon`(@TempDir contents: Path) {
        pack(
            contents, "custom",
            "items:\n  soulpiercer:\n    material: BOW\n    texture: item/soulpiercer\n  plain_bow:\n    material: BOW\n    texture: item/plain_bow\n",
            "item/soulpiercer", "item/soulpiercer_pulling_0", "item/soulpiercer_pulling_1", "item/soulpiercer_pulling_2", "item/plain_bow",
        )
        val files = ResourcePackBuilder.entries(loader(contents).load()).mapValues { String(it.value, StandardCharsets.UTF_8) }
        val definition = files.getValue("assets/custom/items/soulpiercer.json")
        assertContains(definition, "\"property\":\"minecraft:using_item\"")
        assertContains(definition, "\"property\":\"minecraft:use_duration\"")
        assertContains(definition, """{"threshold":0.65,"model":{"type":"minecraft:model","model":"custom:item/soulpiercer_pulling_1"}}""")
        assertContains(definition, """"fallback":{"type":"minecraft:model","model":"custom:item/soulpiercer_pulling_0"}""")
        assertEquals(
            """{"parent":"minecraft:item/bow","textures":{"layer0":"custom:item/soulpiercer_pulling_2"}}""",
            files["assets/custom/models/item/soulpiercer_pulling_2.json"],
        )
        assertEquals("png:item/soulpiercer_pulling_1", files["assets/custom/textures/item/soulpiercer_pulling_1.png"])
        // No frames: an ordinary flat icon.
        assertEquals("""{"model":{"type":"minecraft:model","model":"custom:item/plain_bow"}}""", files["assets/custom/items/plain_bow.json"])
    }

    @Test
    fun `a bow with only some draw frames is a config error`(@TempDir contents: Path) {
        pack(contents, "custom", "items:\n  soulpiercer:\n    material: BOW\n    texture: item/soulpiercer\n", "item/soulpiercer", "item/soulpiercer_pulling_0")
        val error = assertFailsWith<ContentPackException> { loader(contents).load() }
        assertContains(error.message!!, "textures/item/soulpiercer_pulling_1.png")
    }

    @Test
    fun `shields get a 3D board and handle with vanilla's held and blocking poses`(@TempDir contents: Path) {
        pack(contents, "custom", "items:\n  aegis:\n    material: SHIELD\n    texture: item/aegis\n", "item/aegis")
        val files = ResourcePackBuilder.entries(loader(contents).load()).mapValues { String(it.value, StandardCharsets.UTF_8) }
        val definition = files.getValue("assets/custom/items/aegis.json")
        assertContains(definition, """"on_true":{"type":"minecraft:model","model":"custom:item/aegis_blocking"}""")
        assertContains(definition, """"scale":[1,-1,-1]""")
        val held = files.getValue("assets/custom/models/item/aegis.json")
        assertContains(held, """"shield":"custom:item/aegis"""")
        assertContains(held, """"from":[-6,-11,-2],"to":[6,11,-1]""")
        assertContains(held, """"firstperson_righthand":{"rotation":[0,180,5],"translation":[-10,1.75,-10]""")
        assertContains(files.getValue("assets/custom/models/item/aegis_blocking.json"), """"thirdperson_righthand":{"rotation":[45,155,0]""")
        assertEquals("png:item/aegis", files["assets/custom/textures/item/aegis.png"])
    }

    @Test
    fun `personal elytra skins - personal flag, elytra chest slot and a wings texture`(@TempDir contents: Path) {
        pack(
            contents, "custom",
            """
            equipment:
              star_wings:
                wings: armor/star_wings
            items:
              star_elytra:
                material: ELYTRA
                texture: item/star_elytra
                equipment: star_wings
                personal: true
              plain:
                material: PAPER
            """,
            "item/star_elytra", "armor/star_wings",
        )
        val packs = loader(contents).load()
        val items = packs.single().items.associateBy(CustomItemDefinition::key)
        assertTrue(items.getValue("star_elytra").personal)
        assertFalse(items.getValue("plain").personal)
        assertEquals(ArmorSlot.CHEST, items.getValue("star_elytra").armorSlot)
        val files = ResourcePackBuilder.entries(packs).mapValues { String(it.value, StandardCharsets.UTF_8) }
        assertEquals("""{"layers":{"wings":[{"texture":"custom:star_wings"}]}}""", files["assets/custom/equipment/star_wings.json"])
        assertEquals("png:armor/star_wings", files["assets/custom/textures/entity/equipment/wings/star_wings.png"])
    }

    @Test
    fun `skins are hidden from the players' menu unless they opt in, and need a look`(@TempDir contents: Path) {
        pack(
            contents, "custom",
            "items:\n  star_skin:\n    material: ELYTRA\n    texture: item/star\n    skin: true\n" +
                "  shown_skin:\n    material: ELYTRA\n    texture: item/star\n    skin: true\n    player-menu: true\n",
            "item/star",
        )
        val skins = loader(contents).load().single().items.associateBy(CustomItemDefinition::key)
        assertTrue(skins.getValue("star_skin").skin)
        assertFalse(skins.getValue("star_skin").playerMenu, "a skin is hidden from /items by default")
        assertTrue(skins.getValue("shown_skin").playerMenu, "player-menu: true shows a skin in /items (a preview)")
        val bare = contents.resolve("bare")
        pack(bare, "custom", "items:\n  star_skin:\n    material: ELYTRA\n    skin: true\n")
        assertContains(assertFailsWith<ContentPackException> { loader(bare).load() }.message!!, "a skin needs a texture or model-file")
    }

    @Test
    fun `each skin has a permission other plugins can grant`(@TempDir contents: Path) {
        pack(
            contents, "custom",
            "items:\n  heart_wings:\n    material: ELYTRA\n    texture: item/h\n    skin: true\n" +
                "  star_wings:\n    material: ELYTRA\n    texture: item/h\n    skin: true\n    permission: Cosmetics.Elytra.Stars\n",
            "item/h",
        )
        val items = loader(contents).load().single().items.associateBy(CustomItemDefinition::key)
        assertEquals("femitems.skins.custom.heart_wings", items.getValue("heart_wings").skinPermission)
        assertEquals("cosmetics.elytra.stars", items.getValue("star_wings").skinPermission)
        val notSkin = contents.resolve("other")
        pack(notSkin, "custom", "items:\n  x:\n    material: PAPER\n    permission: a.b\n")
        assertContains(assertFailsWith<ContentPackException> { loader(notSkin).load() }.message!!, "permission is only for skins")
    }

    @Test
    fun `a skin voucher names a skin from any pack`(@TempDir contents: Path) {
        val skins = "items:\n  heart_wings:\n    material: ELYTRA\n    texture: item/h\n    skin: true\n"
        pack(
            contents, "custom",
            skins + "  heart_voucher:\n    material: PAPER\n    unlocks-skin: heart_wings\n" +
                "  other_voucher:\n    material: PAPER\n    unlocks-skin: Custom:Heart_Wings\n",
            "item/h",
        )
        val items = loader(contents).load().single().items.associateBy(CustomItemDefinition::key)
        assertEquals("custom:heart_wings", items.getValue("heart_voucher").unlocksSkin, "a bare key means this pack")
        assertEquals("custom:heart_wings", items.getValue("other_voucher").unlocksSkin)
        assertEquals(null, items.getValue("heart_wings").unlocksSkin)
        assertTrue(items.getValue("heart_voucher").playerMenu, "vouchers are listed in /items (they're boss loot)")

        fun error(extra: String): String {
            val dir = Files.createTempDirectory(contents, "bad")
            pack(dir, "custom", skins + extra, "item/h")
            return assertFailsWith<ContentPackException> { loader(dir).load() }.message!!
        }
        assertContains(error("  v:\n    material: PAPER\n    unlocks-skin: custom:missing_wings\n"), "unlocks-skin: unknown skin 'custom:missing_wings'")
        assertContains(error("  plain:\n    material: PAPER\n  v:\n    material: PAPER\n    unlocks-skin: plain\n"), "'custom:plain' isn't a skin")
        assertContains(error("  v:\n    material: ELYTRA\n    texture: item/h\n    skin: true\n    unlocks-skin: heart_wings\n"), "a skin can't be a voucher")
    }

    @Test
    fun `menu-row is a whole number from 1 to 99`(@TempDir contents: Path) {
        pack(contents, "custom", "items:\n  a:\n    material: PAPER\n    menu-row: 2\n  b:\n    material: PAPER\n")
        val items = loader(contents).load().single().items.associateBy(CustomItemDefinition::key)
        assertEquals(2, items.getValue("a").menuRow)
        assertEquals(null, items.getValue("b").menuRow)
        for (bad in listOf("0", "100", "two", "1.5")) {
            val dir = Files.createTempDirectory(contents, "bad")
            pack(dir, "custom", "items:\n  a:\n    material: PAPER\n    menu-row: $bad\n")
            assertContains(assertFailsWith<ContentPackException> { loader(dir).load() }.message!!, "menu-row must be a whole number from 1 to 99")
        }
    }

    @Test
    fun `bound and untradeable point to personal`(@TempDir contents: Path) {
        pack(contents, "custom", "items:\n  x:\n    material: PAPER\n    bound: true\n")
        assertContains(assertFailsWith<ContentPackException> { loader(contents).load() }.message!!, "personal")
    }

    @Test
    fun `resource pack zip is deterministic and changes when content changes`(@TempDir contents: Path) {
        val folder = platinum(contents)
        val first = ResourcePackBuilder.build(loader(contents).load())
        val second = ResourcePackBuilder.build(loader(contents).load())
        assertEquals(first.sha1, second.sha1, "unchanged content must not force a re-download")
        assertEquals(40, first.sha1.length)

        val names = ZipInputStream(ByteArrayInputStream(first.bytes)).use { zip ->
            generateSequence { zip.nextEntry }.map { it.name }.toList()
        }
        assertEquals(names.sorted(), names)
        assertTrue("pack.mcmeta" in names)

        Files.write(folder.resolve("textures/item/platinum_sword.png"), "png:retextured".toByteArray())
        assertNotEquals(first.sha1, ResourcePackBuilder.build(loader(contents).load()).sha1)
    }

    @Test
    fun `json strings are escaped`() {
        assertEquals("\"a\\\"b\\\\c\\n\"", ResourcePackBuilder.quote("a\"b\\c\n"))
    }

    // ------------------------------------------------------------------ settings

    @Test
    fun `self-host pack url uses the address the player joined with unless a public url is set`() {
        val pack = BuiltResourcePack(byteArrayOf(1, 2, 3))
        val defaults = ResourcePackSettings()
        assertEquals("http://play.example.com:8163/${pack.sha1}.zip", defaults.selfHostUrlFor(pack, "play.example.com"))
        assertEquals("http://localhost:8163/${pack.sha1}.zip", defaults.selfHostUrlFor(pack, null))
        assertEquals("http://[::1]:8163/${pack.sha1}.zip", defaults.selfHostUrlFor(pack, "::1"))
        val custom = ResourcePackSettings(selfHostPublicUrl = "https://cdn.example.com/packs/")
        assertEquals("https://cdn.example.com/packs/${pack.sha1}.zip", custom.selfHostUrlFor(pack, "ignored"))
    }

    @Test
    fun `resource pack settings default to external hosting and validate`() {
        assertEquals(ResourcePackSettings(mode = PackMode.EXTERNAL), ResourcePackSettings.from(null))
        val external = ResourcePackSettings.from(YamlConfiguration().apply {
            set("mode", "external")
            set("url", "https://download.example.net/pack/abc.zip")
            set("required", true)
        })
        assertEquals(PackMode.EXTERNAL, external.mode)
        assertEquals("https://download.example.net/pack/abc.zip", external.url)
        assertTrue(external.required)
        val selfHost = ResourcePackSettings.from(YamlConfiguration().apply {
            set("mode", "self-host")
            set("self-host.port", 9000)
            set("self-host.public-url", "http://pack.example.com")
        })
        assertEquals(ResourcePackSettings(mode = PackMode.SELF_HOST, selfHostPort = 9000, selfHostPublicUrl = "http://pack.example.com"), selfHost)
        assertEquals(PackMode.OFF, ResourcePackSettings.from(YamlConfiguration().apply { set("mode", "off") }).mode)
        assertEquals(PackMode.OFF, ResourcePackSettings.from(YamlConfiguration().apply { set("enabled", false) }).mode)
        // 2.2.0 configs (enabled/port/public-url at the top level) keep self-hosting.
        val legacy = ResourcePackSettings.from(YamlConfiguration().apply { set("enabled", true); set("port", 8163) })
        assertEquals(PackMode.SELF_HOST, legacy.mode)
        assertFailsWith<IllegalArgumentException> { ResourcePackSettings.from(YamlConfiguration().apply { set("mode", "cloud") }) }
        assertFailsWith<IllegalArgumentException> { ResourcePackSettings.from(YamlConfiguration().apply { set("url", "ftp://x") }) }
        assertFailsWith<IllegalArgumentException> { ResourcePackSettings.from(YamlConfiguration().apply { set("self-host.port", 70000) }) }
    }

    @Test
    fun `mode off written as plain yaml is read as off, not rejected`() {
        // YAML 1.1 turns unquoted off/no into the boolean false; that used to reject the whole config.yml.
        for (text in listOf("mode: off", "mode: no", "mode: false", "mode: \"off\"", "mode: OFF")) {
            val section = YamlConfiguration().apply { loadFromString(text) }
            assertEquals(PackMode.OFF, ResourcePackSettings.from(section).mode, "for '$text'")
        }
        val external = YamlConfiguration().apply { loadFromString("mode: external\nurl: https://x/p.zip") }
        assertEquals(PackMode.EXTERNAL, ResourcePackSettings.from(external).mode)
    }

    @Test
    fun `uploaded pack is verified by downloading it and comparing sha1`() {
        val pack = BuiltResourcePack("current pack".toByteArray())
        val served = java.util.concurrent.atomic.AtomicReference("current pack".toByteArray())
        val http = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        http.createContext("/pack.zip") { exchange ->
            val body = served.get()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        http.start()
        try {
            val url = "http://127.0.0.1:${http.address.port}/pack.zip"
            assertEquals(ExternalPackStatus.Verified(url, pack.sha1), ExternalPackVerifier.verify(url, pack.sha1))

            served.set("an older pack".toByteArray())
            val outdated = ExternalPackVerifier.verify(url, pack.sha1)
            assertTrue(outdated is ExternalPackStatus.Outdated, "$outdated")
            assertEquals(BuiltResourcePack("an older pack".toByteArray()).sha1, (outdated as ExternalPackStatus.Outdated).remoteSha1)

            val missing = ExternalPackVerifier.verify("http://127.0.0.1:${http.address.port}/gone.zip", pack.sha1)
            assertEquals(ExternalPackStatus.Unreachable("http://127.0.0.1:${http.address.port}/gone.zip", "HTTP 404"), missing)
        } finally {
            http.stop(0)
        }
        val closedPort = java.net.ServerSocket(0).use { it.localPort }
        assertTrue(ExternalPackVerifier.verify("http://127.0.0.1:$closedPort/pack.zip", pack.sha1) is ExternalPackStatus.Unreachable)
        assertEquals(ExternalPackStatus.NotConfigured, ExternalPackVerifier.verify("", pack.sha1))
    }

    @Test
    fun `pack checks leave no http client threads behind`() {
        fun clientThreads() = Thread.getAllStackTraces().keys.count { it.isAlive && it.name.startsWith("HttpClient-") }
        val http = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        http.createContext("/pack.zip") { exchange ->
            exchange.sendResponseHeaders(200, 3)
            exchange.responseBody.use { it.write(byteArrayOf(1, 2, 3)) }
        }
        http.start()
        val before = clientThreads()
        try {
            repeat(5) { ExternalPackVerifier.verify("http://127.0.0.1:${http.address.port}/pack.zip", "x") }
        } finally {
            http.stop(0)
        }
        val deadline = System.currentTimeMillis() + 5_000
        while (clientThreads() > before && System.currentTimeMillis() < deadline) Thread.sleep(50)
        assertEquals(before, clientThreads(), "pack checks leaked HttpClient threads (would pin the plugin class loader)")
    }

    @Test
    fun `a pack download that stalls halfway reports instead of hanging`() {
        // Headers and half the file, then nothing: before 2.66.1 the check waited forever and never reported.
        val release = java.util.concurrent.CountDownLatch(1)
        val http = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        http.createContext("/pack.zip") { exchange ->
            exchange.sendResponseHeaders(200, 1000)
            exchange.responseBody.write(ByteArray(500))
            exchange.responseBody.flush()
            release.await(20, java.util.concurrent.TimeUnit.SECONDS)
            runCatching { exchange.close() }
        }
        http.executor = java.util.concurrent.Executors.newCachedThreadPool()
        http.start()
        try {
            val started = System.currentTimeMillis()
            val status = ExternalPackVerifier.verify("http://127.0.0.1:${http.address.port}/pack.zip", "x", java.time.Duration.ofSeconds(1))
            val took = System.currentTimeMillis() - started
            assertTrue(status is ExternalPackStatus.Unreachable, "expected Unreachable, got $status")
            assertTrue(took < 10_000, "the check took ${took} ms despite a 1 s deadline")
        } finally {
            release.countDown()
            http.stop(0)
        }
    }

    @Test
    fun `pack status messages tell the admin what to do`() {
        val plain = PlainTextComponentSerializer.plainText()
        assertEquals(
            "[FemItems] Resource pack not sent yet. Upload plugins/FemItems/resourcepack/femitems-items.zip to mc-packs.net and put its download link in resource-pack.url, then /femitems pack.",
            plain.serialize(Messages.packStatus(ExternalPackStatus.NotConfigured, "femitems-items.zip")),
        )
        assertEquals(
            "[FemItems] Resource pack verified; players get it from https://x/p.zip",
            plain.serialize(Messages.packStatus(ExternalPackStatus.Verified("https://x/p.zip", "ab"), "f.zip")),
        )
        assertContains(plain.serialize(Messages.packStatus(ExternalPackStatus.Outdated("u", "ab"), "f.zip")), "Uploaded resource pack is outdated.")
        assertContains(plain.serialize(Messages.packStatus(ExternalPackStatus.Unreachable("u", "HTTP 404"), "f.zip")), "Could not download the resource pack: HTTP 404")
    }

    // ------------------------------------------------------------------ recipes and drops using custom items

    private val customItems = mapOf(
        "blossom_studios:platinum_ingot" to Material.PAPER,
        "blossom_studios:raw_platinum" to Material.PAPER,
        "blossom_studios:platinum_sword" to Material.DIAMOND_SWORD,
    )

    private fun parse(yaml: String) = ConfigParser.parse(
        YamlConfiguration().apply { loadFromString(yaml.trimIndent()) },
        maxStackSizeProvider = { 64 },
        enchantmentValidator = { true },
        customItems = customItems,
        customStackSize = { id -> if (id.endsWith("sword")) 1 else 64 },
    )

    @Test
    fun `recipes accept custom item ingredients and results, and smelting recipes`() {
        val parsed = parse(
            """
            recipes:
              platinum_sword:
                type: shaped
                shape: ["I", "I", "S"]
                ingredients:
                  I: blossom_studios:platinum_ingot
                  S: minecraft:stick
                result:
                  item: blossom_studios:platinum_sword
              raw_platinum_smelt:
                type: smelting
                ingredient: blossom_studios:raw_platinum
                machines: [furnace, blast_furnace]
                experience: 0.7
                cook-time: 100
                result:
                  item: blossom_studios:platinum_ingot
                  amount: 2
            mobs:
              grunt:
                entity: ZOMBIE
                entity-tag: test.grunt
                drops:
                  - { item: blossom_studios:raw_platinum, min: 1, max: 2, chance: 0.5 }
            """,
        )
        val sword = parsed.recipes[0] as ShapedRecipeDefinition
        assertEquals(Ingredient.Custom("blossom_studios:platinum_ingot"), sword.ingredients['I'])
        assertEquals(Ingredient.Vanilla(Material.STICK), sword.ingredients['S'])
        assertEquals("blossom_studios:platinum_sword", sword.result.customItem)
        assertEquals(Material.DIAMOND_SWORD, sword.result.material)

        val smelt = parsed.recipes[1] as CookingRecipeDefinition
        assertEquals(Ingredient.Custom("blossom_studios:raw_platinum"), smelt.ingredient)
        assertEquals(listOf(CookingMachine.FURNACE, CookingMachine.BLAST_FURNACE), smelt.machines)
        assertEquals(0.7f, smelt.experience)
        assertEquals(100, smelt.cookTime)
        assertEquals(2, smelt.result.amount)

        val drop = parsed.mobRules.single().drops.single()
        assertEquals("blossom_studios:raw_platinum", drop.customItem)
        assertEquals(Material.PAPER, drop.material)
        val rolled = ConfigParser.rollDrops(parsed.mobRules, org.bukkit.entity.EntityType.ZOMBIE, null, kotlin.random.Random(1), setOf("test.grunt"))
        rolled.forEach { assertEquals("blossom_studios:raw_platinum", it.customItem) }
    }

    @Test
    fun `drops and recipes with missing custom items are skipped while the rest still loads`() {
        val parsed = parse(
            """
            mobs:
              boss:
                entity: ZOMBIE
                entity-tag: t
                drops:
                  - { item: ghost:sword, chance: 0.12 }
                  - { material: DIAMOND, min: 2, max: 2 }
            recipes:
              uses_ghost:
                type: shapeless
                ingredients: [ghost:item]
                result: { material: STONE }
              makes_ghost:
                type: shapeless
                ingredients: [STONE]
                result: { item: ghost:item }
              fine:
                type: shapeless
                ingredients: [DIRT]
                result: { material: STONE }
            """,
        )
        assertEquals(listOf(Material.DIAMOND), parsed.mobRules.single().drops.map { it.material }, "only the missing drop is left out")
        assertEquals(listOf("fine"), parsed.recipes.map { it.id })
        assertEquals(3, parsed.skipped.size)
        assertContains(parsed.skipped[0], "mobs.boss")
        assertContains(parsed.skipped[0], "ghost:sword")
        assertContains(parsed.skipped[1], "recipes.uses_ghost skipped: Unknown custom item in recipes.uses_ghost: ghost:item")
        assertContains(parsed.skipped[2], "recipes.makes_ghost skipped")
        // Reading drops on their own (no skip list) still reports it as an error.
        assertFailsWith<dev.femitems.plugin.MissingCustomItemException> {
            ConfigParser.readMobRules(YamlConfiguration().apply { loadFromString("mobs:\n  m:\n    entity: ZOMBIE\n    entity-tag: t\n    drops:\n      - { item: ghost:x }\n") })
        }
    }

    @Test
    fun `smithing recipes read template, base and addition, with optional slots`() {
        val parsed = parse(
            """
            recipes:
              upgrade:
                type: smithing
                template: netherite_upgrade_smithing_template
                base: minecraft:netherite_sword
                addition: blossom_studios:platinum_ingot
                result:
                  item: blossom_studios:platinum_sword
              bare:
                type: smithing
                template: none
                base: blossom_studios:platinum_sword
                result:
                  material: NETHERITE_SWORD
            """,
        )
        val upgrade = parsed.recipes[0] as dev.femitems.plugin.SmithingRecipeDefinition
        assertEquals(Ingredient.Vanilla(Material.NETHERITE_UPGRADE_SMITHING_TEMPLATE), upgrade.template)
        assertEquals(Ingredient.Vanilla(Material.NETHERITE_SWORD), upgrade.base)
        assertEquals(Ingredient.Custom("blossom_studios:platinum_ingot"), upgrade.addition)
        assertEquals("blossom_studios:platinum_sword", upgrade.result.customItem)
        val bare = parsed.recipes[1] as dev.femitems.plugin.SmithingRecipeDefinition
        assertNull(bare.template)
        assertNull(bare.addition)
        assertEquals(Ingredient.Custom("blossom_studios:platinum_sword"), bare.base)

        fun error(yaml: String) = assertFailsWith<IllegalArgumentException> { parse(yaml) }.message!!
        assertContains(error("recipes:\n  r:\n    type: smithing\n    addition: DIAMOND\n    result: { material: STONE }\n"), "recipes.r.base is required")
        assertContains(error("recipes:\n  r:\n    type: smithing\n    base: NOT_AN_ITEM\n    result: { material: STONE }\n"), "Unknown ingredient in recipes.r.base")
        // A smithing recipe naming a missing custom item is skipped like any other recipe.
        val skipped = parse("recipes:\n  r:\n    type: smithing\n    base: DIAMOND_SWORD\n    addition: blossom_studios:ghost\n    result: { material: STONE }\n")
        assertTrue(skipped.recipes.isEmpty())
        assertContains(skipped.skipped.single(), "recipes.r skipped")
    }

    @Test
    fun `bad smelting recipes and invalid custom item use are errors`() {
        fun error(yaml: String) = assertFailsWith<IllegalArgumentException> { parse(yaml) }.message!!
        assertContains(error("recipes:\n  r:\n    type: shapeless\n    ingredients: [STONE]\n    result: { item: blossom_studios:platinum_sword, amount: 2 }\n"), "invalid amount")
        assertContains(error("recipes:\n  r:\n    type: smelting\n    result: { material: STONE }\n"), "ingredient is required")
        assertContains(error("recipes:\n  r:\n    type: smelting\n    ingredient: COBBLESTONE\n    machines: [oven]\n    result: { material: STONE }\n"), "unknown machine 'oven'")
        assertContains(error("recipes:\n  r:\n    type: cooking\n    result: { material: STONE }\n"), "shaped, shapeless, smelting or smithing")
        assertContains(
            error("mobs:\n  m:\n    entity: ZOMBIE\n    entity-tag: t\n    drops:\n      - { item: blossom_studios:raw_platinum, random-enchantment: true }\n"),
            "random-enchantment cannot be used with item",
        )
    }

    @Test
    fun `content pack errors point at the right line`(@TempDir contents: Path) {
        val folder = pack(contents, "ns", "items:\n  good:\n    material: PAPER\n    texture: t\n  broken:\n    material: PAPER\n    texture: t\n    attributes:\n      speediness: 1\n", "t")
        val error = assertFailsWith<ContentPackException> { loader(contents).load() }
        assertEquals(folder.resolve("items.yml").toFile(), error.file)
        // items.broken.attributes -> the broken item's attributes line (not "items.yml" from the path).
        assertEquals(8, ConfigParser.findErrorLine(error, error.file))
    }

    // ------------------------------------------------------------------ messages

    @Test
    fun `messages mention custom items only when there are some`() {
        val plain = PlainTextComponentSerializer.plainText()
        assertEquals("[FemItems] Config reloaded. (1 mob rules, 3 recipes)", plain.serialize(Messages.reloaded(1, 3)))
        assertEquals("[FemItems] Config reloaded. (1 mob rules, 3 recipes, 2 custom items)", plain.serialize(Messages.reloaded(1, 3, 2)))
        assertEquals("[FemItems] Config error at line 6. (hover for details)", plain.serialize(Messages.configError(6, "x")))
        assertEquals(
            "[FemItems] Content pack error in contents/ns/items.yml at line 4. (hover for details)",
            plain.serialize(Messages.configError(4, "x", "contents/ns/items.yml")),
        )
        assertEquals("[FemItems] Gave 2x ns:sword to Lucy.", plain.serialize(Messages.gaveCustomItem(2, "ns:sword", "Lucy")))
    }

    // ------------------------------------------------------------------ item browser

    @Test
    fun `browser groups items automatically and by custom category, in a stable order`(@TempDir contents: Path) {
        pack(
            contents, "ns",
            """
            items:
              ingot: { material: PAPER, texture: t }
              gem: { material: PAPER, texture: t, category: Gems }
              blade: { material: NETHERITE_SWORD, texture: t }
              axe: { material: NETHERITE_AXE, texture: t }
              war_axe: { material: NETHERITE_AXE, texture: t, category: weapons }
              helmet: { material: NETHERITE_HELMET, texture: t }
              hat: { material: PAPER, texture: t, slot: head }
              shard: { material: PAPER, texture: t, category: gems }
              bow: { material: BOW, texture: t }
            """,
            "t",
        )
        val categories = ItemCategories.group(loader(contents).load().single().items)
        assertEquals(
            listOf(
                ItemCategory("Weapons", listOf("ns:blade", "ns:war_axe", "ns:bow")),
                ItemCategory("Tools", listOf("ns:axe")),
                ItemCategory("Armor", listOf("ns:helmet", "ns:hat")),
                ItemCategory("Gems", listOf("ns:gem", "ns:shard")),
                ItemCategory("Other", listOf("ns:ingot")),
            ),
            categories,
            "fixed categories first, then custom ones (case-insensitive, first spelling wins), Other last",
        )
    }

    @Test
    fun `the browser lists sets under Armor Sets with their bonus in plain words`() {
        val categories = listOf(
            ItemCategory("Weapons", listOf("ns:sword")),
            ItemCategory("Tidecaller", listOf("ns:tide_helmet", "ns:tide_boots")),
            ItemCategory("Reinforced", listOf("ns:r_helmet", "ns:r_ingot")),
        )
        val setPieces = setOf("ns:tide_helmet", "ns:tide_boots", "ns:r_helmet")
        assertEquals(
            listOf("Weapons", "Reinforced"),
            ItemCategories.withoutSetOnly(categories, setPieces).map(ItemCategory::name),
            "a category of only set pieces moves under Armor Sets; one with other items stays",
        )

        val set = SetBonusDefinition(
            "ns", "bulwark", "Bulwark", listOf("ns:a", "ns:b"),
            effects = listOf(SetEffect(NamespacedKey.minecraft("water_breathing"), 1), SetEffect(NamespacedKey.minecraft("speed"), 2)),
            attributes = listOf(
                AttributeSpec(NamespacedKey.minecraft("armor"), 4.0),
                AttributeSpec(NamespacedKey.minecraft("max_health"), -4.0),
                AttributeSpec(NamespacedKey.minecraft("max_health"), 2.0),
                AttributeSpec(NamespacedKey.minecraft("movement_speed"), -0.1, ModifierOperation.MULTIPLY_BASE),
                AttributeSpec(NamespacedKey.minecraft("knockback_resistance"), 0.25),
            ),
        )
        assertEquals(
            listOf("Water Breathing", "Speed II", "+4 Armor", "-2 hearts", "+1 heart", "-10% Movement Speed", "+25% Knockback Resistance"),
            ItemCategories.describeBonus(set),
        )
    }

    @Test
    fun `a set lives in its own category when that category has other items, else under Armor Sets`() {
        fun set(key: String, vararg pieces: String) = SetBonusDefinition("ns", key, null, pieces.toList(), emptyList(), listOf(AttributeSpec(NamespacedKey.minecraft("max_health"), 2.0)))
        val categories = listOf(
            ItemCategory("Platinum", listOf("ns:p_ingot", "ns:p_helmet", "ns:p_boots", "ns:p_sword")),
            ItemCategory("Tidecaller", listOf("ns:t_helmet", "ns:t_boots")),
        )
        val homes = ItemCategories.setHomes(categories, listOf(set("platinum", "ns:p_helmet", "ns:p_boots"), set("tidecaller", "ns:t_helmet", "ns:t_boots")))
        assertEquals(mapOf("ns:platinum" to "Platinum", "ns:tidecaller" to null), homes)

        // Pages hold 4 rows of 7; one set icon takes a row of its own: 1 + ceil(100 / 7) = 16 rows = 4 pages.
        val ids = (1..100).map { "ns:i$it" }
        assertEquals(4, ItemCategories.categoryPageCount(1, ids.size))
        assertEquals(1, ItemCategories.categoryPageCount(0, 28))
        assertEquals(2, ItemCategories.categoryPageCount(0, 29))
        assertEquals(1, ItemCategories.categoryPageCount(1, 21))
        assertEquals(2, ItemCategories.categoryPageCount(1, 22))
        assertEquals(1, ItemCategories.categoryPageCount(0, 0))
    }

    @Test
    fun `category pages show set icons first, then the items from the next row, each row centred`() {
        val Set = ItemCategories.Cell::SetIcon
        val Item = ItemCategories.Cell::Item
        // Six boss sets and two loose items: the sets centred on row 1 (slots 10-15 of 10-16), the items on row 2.
        assertEquals(
            (0..5).associate { 10 + it to Set(it) } + mapOf(21 to Item(0), 22 to Item(1)),
            ItemCategories.categoryLayout(6, 2, 0),
        )
        // No sets: the items start on row 1; a full row fills columns 1-7, the rest is centred.
        assertEquals((0..6).associate { 10 + it to Item(it) } + mapOf(21 to Item(7), 22 to Item(8), 23 to Item(9)), ItemCategories.categoryLayout(0, 10, 0))
        assertEquals(mapOf(13 to Item(0)), ItemCategories.categoryLayout(0, 1, 0))
        // Paging: 10 sets take two rows, 30 items five more: page 1 has the last 3 item rows (items 14-29).
        assertEquals(2, ItemCategories.categoryPageCount(10, 30))
        val second = ItemCategories.categoryLayout(10, 30, 1)
        assertEquals((10..16).associateWith { Item(it + 4) } + (19..25).associateWith { Item(it + 2) } + mapOf(30 to Item(28), 31 to Item(29)), second)
        assertEquals(mapOf(13 to Set(0)), ItemCategories.categoryLayout(1, 0, 5), "a page past the end shows the last one")
        // menu-row: the boss page. Six sets on row 1; their six elytra skins (menu-row 1) right under them on row 2;
        // the greatsword (menu-row 2) alone in the middle of row 3; the Champion's elytra (menu-row 3) under it.
        // Listed out of order on purpose: the numbers decide, items without one come last.
        val rows = listOf(2, 3, 1, 1, 1, 1, 1, 1, null)
        val boss = ItemCategories.categoryLayout(6, rows.size, 0, rows)
        assertEquals(
            (0..5).associate { 10 + it to Set(it) } + (2..7).associate { 17 + it to Item(it) } + mapOf(31 to Item(0), 40 to Item(1)),
            boss,
        )
        assertEquals(2, ItemCategories.categoryPageCount(6, rows.size, rows), "the item without a row goes to page 2")
        assertEquals(mapOf(13 to Item(8)), ItemCategories.categoryLayout(6, rows.size, 1, rows))
        // The main menu: entries centred in rows of 7 from row 1.
        assertEquals(listOf(12, 13, 14), ItemCategories.centredSlots(3))
        assertEquals((10..16).toList() + listOf(21, 22), ItemCategories.centredSlots(9))
        // items.yml's categories: order first (any case), the rest after in their default order.
        assertEquals(
            listOf("Crafted Gear", "Armor Sets", "Platinum", "Weapons", "Boss Loot"),
            ItemCategories.ordered(listOf("Weapons", "Boss Loot", "Platinum", "Crafted Gear", "Armor Sets"), listOf("crafted gear", "Armor Sets", "Platinum", "Missing")),
        )
        // The main menu's border: inner slots of a 4-row menu are rows 1-2, columns 1-7.
        assertEquals((10..16).toList() + (19..25).toList(), ItemCategories.innerSlots(36))
    }

    @Test
    fun `Weapons and Tools stay on the menu when empty, and a set row shows its weapon`() {
        val categories = listOf(ItemCategory("Armor", listOf("ns:helm")), ItemCategory("Boss Loot", listOf("ns:axe", "ns:a", "ns:b")), ItemCategory("Other", listOf("ns:gem")))
        assertEquals(listOf("Weapons", "Tools", "Armor", "Boss Loot", "Other"), ItemCategories.withFixedEntries(categories).map(ItemCategory::name))
        assertEquals(emptyList(), ItemCategories.withFixedEntries(categories).first().ids)
        val present = listOf(ItemCategory("Weapons", listOf("ns:sword")), ItemCategory("Tools", listOf("ns:pick")), ItemCategory("Gems", listOf("ns:ruby")))
        assertEquals(present, ItemCategories.withFixedEntries(present), "nothing missing: unchanged")

        val set = SetBonusDefinition(
            "ns", "jarl", null, listOf("ns:a", "ns:b"), emptyList(), listOf(AttributeSpec(NamespacedKey.minecraft("armor"), 1.0)),
            weapon = WeaponBonus(listOf("ns:axe", "ns:elsewhere"), listOf(AttributeSpec(NamespacedKey.minecraft("attack_damage"), 1.0))),
        )
        assertEquals(listOf("ns:axe"), ItemCategories.rowWeapons(set, categories[1]), "only weapons in the same tab join the row")
        assertEquals(emptyList(), ItemCategories.rowWeapons(set, null))
        assertEquals(mapOf("ns:jarl" to "Boss Loot"), ItemCategories.setHomes(categories, listOf(set)))
    }

    @Test
    fun `browser pages hold 45 items`() {
        val ids = (1..100).map { "ns:item$it" }
        assertEquals(3, ItemCategories.pageCount(ids.size))
        assertEquals(1, ItemCategories.pageCount(0))
        assertEquals((1..45).map { "ns:item$it" }, ItemCategories.page(ids, 0))
        assertEquals((91..100).map { "ns:item$it" }, ItemCategories.page(ids, 2))
        assertEquals(ItemCategories.page(ids, 2), ItemCategories.page(ids, 99), "out-of-range pages clamp to the last")
        assertEquals(ItemCategories.page(ids, 0), ItemCategories.page(ids, -1))
    }

    @Test
    fun `category option is validated`(@TempDir root: Path) {
        val contents = root.resolve("c")
        pack(contents, "ns", "items:\n  a:\n    material: PAPER\n    texture: t\n    category: ${"x".repeat(33)}\n", "t")
        assertContains(assertFailsWith<ContentPackException> { loader(contents).load() }.message!!, "category must be at most 32 characters")
    }

    // ------------------------------------------------------------------ resourcepack/include

    private fun write(root: Path, path: String, text: String) {
        val file = root.resolve(path)
        Files.createDirectories(file.parent)
        Files.writeString(file, text)
    }

    @Test
    fun `included files (music disc sounds, lang) are added to the pack as-is`(@TempDir root: Path) {
        platinum(root.resolve("contents"))
        val include = root.resolve("include")
        write(include, "assets/minecraft/sounds/records/pigstep.ogg", "ogg-bytes")
        write(include, "assets/minecraft/sounds.json", """{"music_disc.pigstep":{"sounds":[{"name":"records/pigstep","stream":true}]}}""")
        write(include, "assets/minecraft/lang/en_us.json", """{"item.minecraft.music_disc_pigstep":"My Song"}""")
        write(include, "pack.mcmeta", "{}")      // the source pack's own metadata: ignored, FemItems writes its own
        write(include, "mctools.json", "{}")
        val included = IncludedFiles.load(include)
        assertEquals(listOf("mctools.json", "pack.mcmeta"), included.ignored)
        assertEquals(3, included.files.size)

        val packs = loader(root.resolve("contents")).load()
        val files = ResourcePackBuilder.entries(packs, extra = included)
        assertEquals("ogg-bytes", String(files.getValue("assets/minecraft/sounds/records/pigstep.ogg")))
        assertContains(String(files.getValue("assets/minecraft/sounds.json")), "music_disc.pigstep")
        assertContains(String(files.getValue("pack.mcmeta")), "\"pack_format\":97", message = "FemItems' own pack.mcmeta is kept")
        assertTrue(files.containsKey("assets/blossom_studios/items/platinum_sword.json"), "custom items are still in the pack")

        val withSounds = ResourcePackBuilder.build(packs, extra = included)
        assertEquals(withSounds.sha1, ResourcePackBuilder.build(packs, extra = IncludedFiles.load(include)).sha1, "deterministic")
        assertNotEquals(ResourcePackBuilder.build(packs).sha1, withSounds.sha1)
        assertEquals(IncludedFiles.EMPTY.files, IncludedFiles.load(root.resolve("missing")).files)
    }

    @Test
    fun `included files must be loadable and must not overwrite generated item files`(@TempDir root: Path) {
        val upper = root.resolve("upper")
        write(upper, "assets/minecraft/sounds/records/MySong.ogg", "x")
        assertContains(assertFailsWith<ContentPackException> { IncludedFiles.load(upper) }.message!!, "only loads lowercase paths")

        platinum(root.resolve("contents"))
        val clash = root.resolve("clash")
        write(clash, "assets/blossom_studios/items/platinum_sword.json", "{}")
        val error = assertFailsWith<ContentPackException> {
            ResourcePackBuilder.entries(loader(root.resolve("contents")).load(), extra = IncludedFiles.load(clash))
        }
        assertContains(error.message!!, "assets/blossom_studios/items/platinum_sword.json clashes with a file FemItems generates")
    }

    // ------------------------------------------------------------------ abilities

    @Test
    fun `teleport ability is read with defaults and validated`(@TempDir root: Path) {
        val contents = root.resolve("ok")
        pack(
            contents, "ns",
            """
            items:
              blink:
                material: DIAMOND_SWORD
                texture: t
                ability: { type: teleport, distance: 5, cooldown: 15 }
              custom:
                material: DIAMOND_SWORD
                texture: t
                ability: { type: TELEPORT, cooldown-message: "&eHold on, {seconds}s" }
              plain: { material: DIAMOND_SWORD, texture: t }
            """,
            "t",
        )
        val items = loader(contents).load().single().items.associateBy(CustomItemDefinition::key)
        assertEquals(ItemAbility(AbilityType.TELEPORT, cooldownSeconds = 15.0, distance = 5.0), items.getValue("blink").ability)
        assertEquals(ItemAbility(AbilityType.TELEPORT, 10.0, "&eHold on, {seconds}s", distance = 5.0), items.getValue("custom").ability)
        assertNull(items.getValue("plain").ability)

        fun error(ability: String): String {
            val folder = root.resolve("e-${System.nanoTime()}")
            pack(folder, "ns", "items:\n  a:\n    material: DIAMOND_SWORD\n    texture: t\n    ability: $ability\n", "t")
            return assertFailsWith<ContentPackException> { loader(folder).load() }.message!!
        }
        assertContains(error("{ distance: 5 }"), "ability.type is required")
        assertContains(error("{ type: meteor }"), "unknown ability 'meteor'")
        assertContains(error("{ type: teleport, distance: 100 }"), "ability.distance must be 1 to 32")
        assertContains(error("{ type: teleport, cooldown: -1 }"), "ability.cooldown must be 0 to 86400")
        assertContains(error("{ type: teleport, range: 5 }"), "ability.range: not an option for teleport")
        assertContains(error("{ type: teleport, power: 2 }"), "ability.power: not an option for teleport")
        assertContains(error("teleport"), "ability must be a section")
    }

    @Test
    fun `every ability type reads its own options with defaults`(@TempDir root: Path) {
        val known = setOf("speed", "strength", "regeneration")
        val effectLoader = { folder: Path ->
            ContentPackLoader(folder, { true }, { true }, effectExists = { it.namespace == "minecraft" && it.key in known })
        }
        val contents = root.resolve("ok")
        pack(
            contents, "ns",
            """
            items:
              leap: { material: PAPER, texture: t, ability: { type: leap, power: 2, cooldown: 5 } }
              leap_default: { material: PAPER, texture: t, ability: { type: leap } }
              heal: { material: PAPER, texture: t, ability: { type: heal, amount: 8 } }
              speed: { material: PAPER, texture: t, ability: { type: effect, effect: speed, level: 2, duration: 30 } }
              strong: { material: PAPER, texture: t, ability: { type: effect, effect: "minecraft:strength" } }
              fire: { material: PAPER, texture: t, ability: { type: fireball, incendiary: true } }
              bolt: { material: PAPER, texture: t, ability: { type: lightning, distance: 25, damage: false } }
              bolt_default: { material: PAPER, texture: t, ability: { type: lightning } }
            """,
            "t",
        )
        val abilities = effectLoader(contents).load().single().items.associate { it.key to it.ability!! }
        assertEquals(ItemAbility(AbilityType.LEAP, 5.0, power = 2.0), abilities["leap"])
        assertEquals(ItemAbility(AbilityType.LEAP, 10.0, power = 1.5), abilities["leap_default"])
        assertEquals(ItemAbility(AbilityType.HEAL, 10.0, amount = 8.0), abilities["heal"])
        assertEquals(ItemAbility(AbilityType.EFFECT, 10.0, effect = NamespacedKey.minecraft("speed"), level = 2, durationSeconds = 30.0), abilities["speed"])
        assertEquals(ItemAbility(AbilityType.EFFECT, 10.0, effect = NamespacedKey.minecraft("strength"), level = 1, durationSeconds = 10.0), abilities["strong"])
        assertEquals(ItemAbility(AbilityType.FIREBALL, 10.0, incendiary = true), abilities["fire"])
        assertEquals(ItemAbility(AbilityType.LIGHTNING, 10.0, distance = 25.0, damage = false), abilities["bolt"])
        assertEquals(ItemAbility(AbilityType.LIGHTNING, 10.0, distance = 20.0, damage = true), abilities["bolt_default"])

        fun error(ability: String): String {
            val folder = root.resolve("e-${System.nanoTime()}")
            pack(folder, "ns", "items:\n  a:\n    material: PAPER\n    texture: t\n    ability: $ability\n", "t")
            return assertFailsWith<ContentPackException> { effectLoader(folder).load() }.message!!
        }
        assertContains(error("{ type: effect }"), "ability.effect is required")
        assertContains(error("{ type: effect, effect: flying }"), "unknown effect 'flying'")
        assertContains(error("{ type: effect, effect: speed, level: 0 }"), "ability.level must be 1 to 255")
        assertContains(error("{ type: leap, power: 9 }"), "ability.power must be 0.1 to 4")
        assertContains(error("{ type: heal, distance: 3 }"), "ability.distance: not an option for heal (options: type, cooldown, cooldown-message, particle, particles, sound, amount)")
        assertContains(error("{ type: nuke }"), "(teleport, leap, heal, effect, fireball, lightning, aura, freeze, drain, shockwave, volley)")
    }

    @Test
    fun `leap always lifts and keeps the look direction`() {
        val flat = Abilities.leapVelocity(org.bukkit.util.Vector(0.0, 0.0, 1.0), 1.5)
        assertEquals(1.5, flat.z, 1e-9)
        assertEquals(0.4, flat.y, 1e-9, "leaping on flat ground still lifts off")
        val down = Abilities.leapVelocity(org.bukkit.util.Vector(0.0, -1.0, 1.0), 2.0)
        assertEquals(0.4, down.y, 1e-9, "looking down never pushes into the ground")
        val up = Abilities.leapVelocity(org.bukkit.util.Vector(0.0, 1.0, 0.0), 1.0)
        assertEquals(1.4, up.y, 1e-9, "straight up is capped at power + 0.4")
    }

    @Test
    fun `a dash stops at the last clear step and never skips over a wall`() {
        assertEquals(5.0, Abilities.farthestClear(5.0) { true })
        // A wall 2.3 blocks ahead blocks every step from 2.25 on: stop at 2.0.
        assertEquals(2.0, Abilities.farthestClear(5.0) { it < 2.25 })
        // A thin wall followed by open space: still stops in front of it.
        assertEquals(1.0, Abilities.farthestClear(5.0) { it < 1.2 || it > 1.6 })
        assertEquals(0.0, Abilities.farthestClear(5.0) { false })
        // Non-multiple distances still reach the full length.
        assertEquals(5.1, Abilities.farthestClear(5.1) { true })
    }

    @Test
    fun `cooldown text rounds up and says second for one`() {
        assertEquals(15, Abilities.secondsLeft(14_200_000_000))
        assertEquals(1, Abilities.secondsLeft(200_000_000))
        assertEquals("&cWait 15 seconds", Abilities.cooldownText(ItemAbility.DEFAULT_COOLDOWN_MESSAGE, 15))
        assertEquals("&cWait 1 second", Abilities.cooldownText(ItemAbility.DEFAULT_COOLDOWN_MESSAGE, 1))
        assertEquals("&eHold on, 3s", Abilities.cooldownText("&eHold on, {seconds}s", 3))
    }

    @Test
    fun `area abilities and volley read their options with safe defaults`(@TempDir root: Path) {
        val contents = root.resolve("ok")
        pack(
            contents, "ns",
            """
            items:
              dagger: { material: PAPER, texture: t, ability: { type: aura, effect: poison, level: 2, duration: 6, radius: 4, cooldown: 15 } }
              axe: { material: PAPER, texture: t, ability: { type: freeze, cooldown: 15 } }
              scythe: { material: PAPER, texture: t, ability: { type: drain, damage: 6, heal-percent: 50, players: true } }
              hammer: { material: PAPER, texture: t, ability: { type: shockwave } }
              bow: { material: PAPER, texture: t, ability: { type: volley, count: 7 } }
              storm: { material: PAPER, texture: t, ability: { type: lightning, fire: true } }
            """,
            "t",
        )
        val a = loader(contents).load().single().items.associate { it.key to it.ability!! }
        assertEquals(ItemAbility(AbilityType.AURA, 15.0, effect = NamespacedKey.minecraft("poison"), level = 2, durationSeconds = 6.0, radius = 4.0), a["dagger"])
        assertEquals(ItemAbility(AbilityType.FREEZE, 15.0, level = 2, durationSeconds = 5.0, radius = 5.0), a["axe"])
        assertEquals(ItemAbility(AbilityType.DRAIN, 10.0, damageAmount = 6.0, healPercent = 50.0, radius = 5.0, players = true), a["scythe"])
        assertEquals(ItemAbility(AbilityType.SHOCKWAVE, 10.0, power = 1.2, damageAmount = 0.0, radius = 5.0), a["hammer"])
        assertEquals(ItemAbility(AbilityType.VOLLEY, 10.0, count = 7), a["bow"])
        assertEquals(ItemAbility(AbilityType.LIGHTNING, 10.0, distance = 20.0, damage = true, fire = true), a["storm"])
        assertTrue(a.values.filter { it.type != AbilityType.DRAIN }.none { it.players }, "other players are only affected when asked for")

        fun error(ability: String): String {
            val folder = root.resolve("e-${System.nanoTime()}")
            pack(folder, "ns", "items:\n  a:\n    material: PAPER\n    texture: t\n    ability: $ability\n", "t")
            return assertFailsWith<ContentPackException> { loader(folder).load() }.message!!
        }
        assertContains(error("{ type: aura }"), "ability.effect is required (e.g. poison")
        assertContains(error("{ type: freeze, radius: 40 }"), "ability.radius must be 1 to 16")
        assertContains(error("{ type: drain, heal-percent: 150 }"), "ability.heal-percent must be 0 to 100")
        assertContains(error("{ type: volley, count: 50 }"), "ability.count must be 1 to 15")
        assertContains(error("{ type: volley, radius: 3 }"), "ability.radius: not an option for volley")
    }

    @Test
    fun `shockwave pushes away from the user and volley fans out evenly`() {
        val push = Abilities.knockback(org.bukkit.util.Vector(0, 64, 0), org.bukkit.util.Vector(3, 64, 4), 1.0)
        assertEquals(0.6, push.x, 1e-9)
        assertEquals(0.8, push.z, 1e-9)
        assertEquals(0.5, push.y, 1e-9)
        val same = Abilities.knockback(org.bukkit.util.Vector(1, 64, 1), org.bukkit.util.Vector(1, 64, 1), 1.0)
        assertEquals(1.0, same.length().let { kotlin.math.hypot(same.x, same.z) }, 1e-9, "a target on the same spot is still pushed")
        assertEquals(listOf(0.0), Abilities.spread(1, 30.0))
        assertEquals(listOf(-15.0, -7.5, 0.0, 7.5, 15.0), Abilities.spread(5, 30.0))
    }

    @Test
    fun `categories set the browser's tab order, icon, colour, border and description`(@TempDir root: Path) {
        pack(
            root, "ns",
            """
            categories:
              Boss Loot:
                icon: ns:mace
                color: "#ff8c42"
                pane: orange
                description: ["Dropped by bosses", "Soulbound"]
              Armor Sets: { icon: diamond_chestplate, description: Full-set bonuses }
              Crafted Gear: {}
            items:
              mace:
                material: MACE
                texture: t
                category: Boss Loot
            """,
            "t",
        )
        val categories = ContentPackLoader(root, { true }, { true }).load().single().categories
        assertEquals(
            listOf(
                CategoryStyle("Boss Loot", "ns:mace", "#ff8c42", Material.ORANGE_STAINED_GLASS_PANE, listOf("Dropped by bosses", "Soulbound")),
                CategoryStyle("Armor Sets", "minecraft:diamond_chestplate", description = listOf("Full-set bonuses")),
                CategoryStyle("Crafted Gear"),
            ),
            categories,
        )

        fun error(yaml: String): String {
            val folder = root.resolve("e-${System.nanoTime()}")
            pack(folder, "ns", "items:\n  a:\n    material: PAPER\n    texture: t\ncategories:\n  Gems:\n    $yaml\n", "t")
            return assertFailsWith<ContentPackException> { ContentPackLoader(folder, { true }, { true }).load() }.message!!
        }
        assertContains(error("icon: ns:missing"), "categories.Gems.icon: unknown custom item 'ns:missing'")
        assertContains(error("icon: not_an_item"), "categories.Gems.icon: unknown item 'not_an_item'")
        assertContains(error("color: red"), "categories.Gems.color must look like")
        assertContains(error("pane: sparkly"), "categories.Gems.pane: unknown colour 'sparkly'")
        assertContains(error("colour: \"#ffffff\""), "categories.Gems.colour: unknown option")
    }

    @Test
    fun `on-hit, soulbound and announce are read, with light limits`(@TempDir root: Path) {
        pack(
            root, "ns",
            """
            items:
              frost:
                material: DIAMOND_AXE
                texture: t
                soulbound: true
                announce: true
                on-hit: { particle: snowflake, particles: 10, sound: block.glass.break, chance: 15, effect: slowness, duration: 1.5 }
              storm:
                material: DIAMOND_SWORD
                texture: t
                on-hit: { chance: 20, effect: slowness, proc-particle: electric_spark, proc-particles: 30, proc-sound: item.trident.thunder, lightning: true }
              plain:
                material: PAPER
                texture: t
              ore:
                material: PAPER
                texture: t
                player-menu: false
              tome:
                material: BOOK
                display-only: true
            """,
            "t",
        )
        val items = ContentPackLoader(
            root, { true }, { true }, effectExists = { it.key == "slowness" }, particleExists = { it == "SNOWFLAKE" || it == "ELECTRIC_SPARK" },
        ).load().single().items.associateBy { it.key }
        assertEquals(
            OnHitEffect(
                chancePercent = 20.0, effect = NamespacedKey.minecraft("slowness"),
                procParticle = "ELECTRIC_SPARK", procParticleCount = 30, procSound = "item.trident.thunder", lightning = true,
            ),
            items.getValue("storm").onHit,
        )
        val frost = items.getValue("frost")
        assertTrue(frost.soulbound)
        assertTrue(frost.announce)
        assertEquals(
            OnHitEffect(
                particle = "SNOWFLAKE", particleCount = 10, sound = "block.glass.break", chancePercent = 15.0,
                effect = NamespacedKey.minecraft("slowness"), durationSeconds = 1.5,
            ),
            frost.onHit,
        )
        val plain = items.getValue("plain")
        assertTrue(!plain.soulbound && !plain.announce && plain.onHit == null)
        assertTrue(plain.playerMenu, "items are in the players' menu by default")
        assertFalse(items.getValue("ore").playerMenu)
        assertFalse(plain.displayOnly, "items are handed out normally by default")
        assertTrue(items.getValue("tome").displayOnly)
        assertTrue(items.getValue("tome").playerMenu, "a display-only item is still listed in /items")

        fun error(option: String): String {
            val folder = root.resolve("e-${System.nanoTime()}")
            pack(folder, "ns", "items:\n  a:\n    material: PAPER\n    texture: t\n    $option\n", "t")
            return assertFailsWith<ContentPackException> {
                ContentPackLoader(folder, { true }, { true }, particleExists = { it == "FLAME" }).load()
            }.message!!
        }
        assertContains(error("on-hit: { particle: dust }"), "on-hit.particle: unknown particle 'DUST'")
        assertContains(error("on-hit: { heal: 10 }"), "on-hit.heal must be 0 to 4")
        assertContains(error("on-hit: { level: 9 }"), "on-hit.level must be 1 to 5")
        assertContains(error("on-hit: { colour: red }"), "on-hit.colour: unknown option")
        assertContains(error("on-hit: { proc-particle: dust }"), "on-hit.proc-particle: unknown particle 'DUST'")
        assertContains(error("on-hit: { proc-particles: 99 }"), "on-hit.proc-particles must be 1 to 60")
        assertContains(error("on-hit: { lightning: maybe }"), "on-hit.lightning must be true or false")
        assertContains(error("on-hit: { proc-sound: 'Bad Sound!' }"), "on-hit.proc-sound: invalid sound")
        assertContains(error("soulbound: yes please"), "soulbound must be true or false")
        assertContains(error("soul-bound: true"), "did you mean soulbound?")
    }

    @Test
    fun `the item fingerprint changes when the definition does and is stable otherwise`(@TempDir root: Path) {
        fun definition(damage: String): CustomItemDefinition {
            val folder = root.resolve("f-${System.nanoTime()}")
            pack(folder, "ns", "items:\n  a:\n    material: DIAMOND_SWORD\n    texture: t\n    attack-damage: $damage\n", "t")
            return loader(folder).load().single().items.single()
        }
        assertEquals(CustomItemService.fingerprint(definition("9")), CustomItemService.fingerprint(definition("9")))
        assertNotEquals(CustomItemService.fingerprint(definition("9")), CustomItemService.fingerprint(definition("10")))
    }

    @Test
    fun `item texts take MiniMessage gradients or ampersand codes`() {
        val plain = PlainTextComponentSerializer.plainText()
        val mini = CustomItemService.legacy("<gradient:#9d4edd:#48cae4><bold>Cosmic Sword</bold></gradient>")
        assertEquals("Cosmic Sword", plain.serialize(mini))
        assertEquals("Frost Axe", plain.serialize(CustomItemService.legacy("&b&lFrost Axe")))
        assertEquals("a < b", plain.serialize(CustomItemService.legacy("a < b")), "a lone < is plain text")
        assertEquals(
            net.kyori.adventure.text.format.TextDecoration.State.FALSE,
            mini.decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC),
        )
    }

    // ------------------------------------------------------------------ armour set bonuses

    private val setItems = """
        items:
          plate_helmet: { material: NETHERITE_HELMET, texture: t }
          plate_chestplate: { material: NETHERITE_CHESTPLATE, texture: t }
          plate_leggings: { material: NETHERITE_LEGGINGS, texture: t }
          plate_boots: { material: NETHERITE_BOOTS, texture: t }
          plate_sword: { material: NETHERITE_SWORD, texture: t }
    """.trimIndent()

    @Test
    fun `armour sets are read with their effects and attributes`(@TempDir root: Path) {
        pack(
            root, "ns",
            setItems + "\n" + """
            sets:
              plate:
                name: "<gradient:#ffffff:#8a7fff>Plate</gradient>"
                pieces: [plate_helmet, ns:plate_chestplate, plate_leggings, plate_boots]
                effects: { regeneration: 1, minecraft:resistance: 2 }
                attributes:
                  max_health: 4
                  movement_speed: { amount: 0.1, operation: multiply_base }
            """.trimIndent(),
            "t",
        )
        val set = loader(root).load().single().sets.single()
        assertEquals("ns:plate", set.id)
        assertEquals(listOf("ns:plate_helmet", "ns:plate_chestplate", "ns:plate_leggings", "ns:plate_boots"), set.pieces)
        assertEquals(listOf(SetEffect(NamespacedKey.minecraft("regeneration"), 1), SetEffect(NamespacedKey.minecraft("resistance"), 2)), set.effects)
        assertEquals(
            listOf(
                AttributeSpec(NamespacedKey.minecraft("max_health"), 4.0),
                AttributeSpec(NamespacedKey.minecraft("movement_speed"), 0.1, ModifierOperation.MULTIPLY_BASE),
            ),
            set.attributes,
        )
        assertEquals("<gradient:#ffffff:#8a7fff>Plate</gradient>", set.name)
    }

    @Test
    fun `armour set mistakes are reported`(@TempDir root: Path) {
        var n = 0
        fun error(setYaml: String): String {
            val folder = root.resolve("case${n++}")
            pack(folder, "ns", setItems + "\nsets:\n" + setYaml.trimIndent().prependIndent("  "), "t")
            return assertFailsWith<ContentPackException> { loader(folder).load() }.message!!
        }
        assertContains(error("plate:\n  pieces: [plate_helmet, plate_ghost]\n  effects: { regeneration: 1 }"), "unknown item 'ns:plate_ghost'")
        assertContains(error("plate:\n  pieces: [plate_helmet, plate_sword]\n  effects: { regeneration: 1 }"), "'ns:plate_sword' is not armour")
        assertContains(error("plate:\n  pieces: [plate_helmet]\n  effects: { regeneration: 1 }"), "needs at least 2 items")
        assertContains(error("plate:\n  pieces: [plate_helmet, plate_boots]"), "needs effects, attributes, immune-to")
        assertContains(error("plate:\n  pieces: [plate_helmet, plate_boots]\n  effects: { regeneration: 11 }"), "must be 1 to 10")
        assertContains(error("plate:\n  pieces: [plate_helmet, plate_boots]\n  effects: { regeneration: 1.5 }"), "must be a whole number")
        assertContains(error("plate:\n  pieces: [plate_helmet, plate_boots]\n  bonus: { regeneration: 1 }"), "sets.plate.bonus: unknown option")
        assertContains(error("plate:\n  pieces: [plate_helmet, plate_boots]\n  attributes: { max_health: { amount: 4, slot: head } }"), "a set bonus has no slot")
        assertContains(error("plate:\n  pieces: [plate_helmet, plate_boots]\n  attributes: { flying: 1 }"), "unknown attribute")
    }

    @Test
    fun `a pack can be split over several files, and an id in two files is refused`(@TempDir root: Path) {
        pack(root, "ns", "categories:\n  Boss Loot: { color: \"#ff5c5c\" }\n", "plate_layer_1", "t")
        val folder = root.resolve("ns")
        fun write(name: String, yaml: String) = Files.writeString(folder.resolve(name), yaml)
        write("equipment.yml", "equipment:\n  plate: { layer-1: plate_layer_1 }\n")
        write(
            "boss-loot.yml",
            "items:\n" +
                "  plate_helmet: { material: NETHERITE_HELMET, texture: t, equipment: plate, category: Boss Loot }\n" +
                "  plate_boots: { material: NETHERITE_BOOTS, texture: t, equipment: plate, category: Boss Loot }\n",
        )
        val goodSets = "sets:\n  plate:\n    pieces: [plate_helmet, plate_boots]\n    attributes: { max_health: 2 }\n"
        write("sets.yml", goodSets)
        val pack = loader(root).load().single()
        assertEquals(listOf("ns:plate_boots", "ns:plate_helmet"), pack.items.map { it.id }.sorted())
        assertEquals(listOf("plate"), pack.sets.map { it.key })
        assertEquals(listOf("Boss Loot"), pack.categories.map { it.name })
        assertEquals("boss-loot.yml", pack.fileOf("items", "plate_helmet").name)
        assertEquals("sets.yml", pack.fileOf("sets", "plate").name)

        // A mistake names the file it's in, not items.yml.
        write("sets.yml", goodSets.replace("plate_boots]", "ghost]"))
        val setError = assertFailsWith<ContentPackException> { loader(root).load() }
        assertEquals("sets.yml", setError.file.name)
        assertContains(setError.message!!, "contents/ns/sets.yml sets.plate.pieces: unknown item 'ns:ghost'")
        write("sets.yml", goodSets)

        // The same item in two files: refused, naming both files.
        write("trophies.yml", "items:\n  plate_boots: { material: PAPER, texture: t }\n")
        val duplicate = assertFailsWith<ContentPackException> { loader(root).load() }
        assertEquals("trophies.yml", duplicate.file.name)
        assertContains(duplicate.message!!, "'plate_boots' is already in boss-loot.yml")
    }

    @Test
    fun `two pieces for the same slot can never complete a set`(@TempDir root: Path) {
        pack(
            root, "ns",
            """
            items:
              plate_helmet: { material: NETHERITE_HELMET, texture: t }
              other_helmet: { material: DIAMOND_HELMET, texture: t }
            sets:
              plate:
                pieces: [plate_helmet, other_helmet]
                attributes: { max_health: 2 }
            """,
            "t",
        )
        assertContains(assertFailsWith<ContentPackException> { loader(root).load() }.message!!, "are both worn on head")
    }

    @Test
    fun `boss set options are read - immunities, when-hit, heal-on-kill and a weapon bonus`(@TempDir root: Path) {
        pack(
            root, "ns",
            setItems + "\n" + """
            sets:
              plate:
                pieces: [plate_helmet, plate_chestplate, plate_leggings, plate_boots]
                immune-to: [poison, minecraft:wither, freezing]
                when-hit: { chance: 20, effect: slowness, level: 2, duration: 2, fire: 3, damage: 1.5, lightning: true, particle: snowflake, particles: 10, sound: item.firecharge.use }
                heal-on-kill: 2
                with-weapon:
                  item: plate_sword
                  attributes: { attack_damage: 1, attack_speed: { amount: 0.1, operation: multiply_total } }
              only_immune:
                pieces: [plate_helmet, plate_boots]
                immune-to: freezing
            """.trimIndent(),
            "t",
        )
        val sets = loader(root).load().single().sets.associateBy(SetBonusDefinition::key)
        val set = sets.getValue("plate")
        assertEquals(listOf(NamespacedKey.minecraft("poison"), NamespacedKey.minecraft("wither")), set.immuneTo)
        assertTrue(set.freezeImmune)
        assertEquals(
            WhenHitEffect(
                particle = "SNOWFLAKE", particleCount = 10, sound = "item.firecharge.use", chancePercent = 20.0,
                effect = NamespacedKey.minecraft("slowness"), level = 2, durationSeconds = 2.0, fireSeconds = 3.0, damage = 1.5, lightning = true,
            ),
            set.whenHit,
        )
        assertEquals(2.0, set.healOnKill)
        assertEquals(
            WeaponBonus(
                listOf("ns:plate_sword"),
                listOf(AttributeSpec(NamespacedKey.minecraft("attack_damage"), 1.0), AttributeSpec(NamespacedKey.minecraft("attack_speed"), 0.1, ModifierOperation.MULTIPLY_TOTAL)),
            ),
            set.weapon,
        )
        // A set may give nothing but an immunity; a single name works as well as a list.
        val onlyImmune = sets.getValue("only_immune")
        assertTrue(onlyImmune.freezeImmune && onlyImmune.immuneTo.isEmpty() && onlyImmune.effects.isEmpty())
    }

    @Test
    fun `boss set option mistakes are reported`(@TempDir root: Path) {
        var n = 0
        fun error(setYaml: String): String {
            val folder = root.resolve("case${n++}")
            pack(folder, "ns", setItems + "\nsets:\n" + setYaml.trimIndent().prependIndent("  "), "t")
            return assertFailsWith<ContentPackException> { loader(folder).load() }.message!!
        }
        val pieces = "plate:\n  pieces: [plate_helmet, plate_boots]\n"
        assertContains(error(pieces + "  effects: { poison: 1 }\n  immune-to: [poison]"), "'poison' is also one of the set's own effects")
        assertContains(error(pieces + "  heal-on-kill: 20"), "heal-on-kill must be 0.5 to 10")
        assertContains(error(pieces + "  heal-on-kill: lots"), "heal-on-kill must be a number")
        assertContains(error(pieces + "  when-hit: { chance: 20, explode: true }"), "when-hit.explode: unknown option")
        assertContains(error(pieces + "  when-hit: { damage: 9 }"), "when-hit.damage must be 0 to 4")
        assertContains(error(pieces + "  when-hit: { lightning: maybe }"), "when-hit.lightning must be true or false")
        assertContains(error(pieces + "  with-weapon: { item: plate_ghost, attributes: { attack_damage: 1 } }"), "with-weapon.item: unknown item 'ns:plate_ghost'")
        assertContains(error(pieces + "  with-weapon: { item: plate_sword }"), "with-weapon.attributes is required")
        assertContains(error(pieces + "  with-weapon: { attributes: { attack_damage: 1 } }"), "with-weapon.item is required")
        assertContains(error(pieces + "  with-weapon: { item: plate_sword, attributes: { attack_damage: { amount: 1, slot: mainhand } } }"), "a set bonus has no slot")
        val effects = root.resolve("effects")
        pack(effects, "ns", setItems + "\nsets:\n" + (pieces + "  immune-to: [glitter]").prependIndent("  "), "t")
        val strict = ContentPackLoader(effects, { true }, { true }, effectExists = { it.key == "poison" })
        assertContains(assertFailsWith<ContentPackException> { strict.load() }.message!!, "immune-to: unknown effect 'glitter'")
    }

    @Test
    fun `the browser describes boss set bonuses in plain words`() {
        val set = SetBonusDefinition(
            "ns", "jarl", null, listOf("ns:a", "ns:b"), emptyList(),
            listOf(AttributeSpec(NamespacedKey.minecraft("knockback_resistance"), 0.3)),
            immuneTo = listOf(NamespacedKey.minecraft("poison")),
            freezeImmune = true,
            whenHit = WhenHitEffect(chancePercent = 20.0, effect = NamespacedKey.minecraft("slowness"), durationSeconds = 2.0, fireSeconds = 3.0),
            healOnKill = 2.0,
            weapon = WeaponBonus(listOf("custom:frost_axe"), listOf(AttributeSpec(NamespacedKey.minecraft("attack_damage"), 1.0))),
        )
        assertEquals(
            listOf(
                "+30% Knockback Resistance", "Immune to Poison, Freezing", "Attackers get 20%: Slowness for 2s, 3s of fire",
                "Heal 1 heart per kill", "With Frost Axe: +1 Attack Damage",
            ),
            ItemCategories.describeBonus(set),
        )
        // A particle-only when-hit adds no line.
        assertEquals(emptyList(), ItemCategories.describeBonus(set.copy(attributes = emptyList(), immuneTo = emptyList(), freezeImmune = false, whenHit = WhenHitEffect(particle = "FLAME"), healOnKill = 0.0, weapon = null)))
    }

    @Test
    fun `replaces looks are read and need lore`(@TempDir root: Path) {
        pack(
            root, "ns",
            """
            items:
              bow:
                material: BOW
                replaces:
                  - { name: "&5Soulpiercer Bow", lore: ["A bow attuned to lost souls."] }
                  - { name: "<gradient:#2bd4c4:#7a5cff>Soulpiercer</gradient>", lore: "<gray>Old look</gray>" }
            """,
        )
        val item = loader(root).load().single().items.single()
        assertEquals(
            listOf(ReplacedLook("&5Soulpiercer Bow", listOf("A bow attuned to lost souls.")), ReplacedLook("<gradient:#2bd4c4:#7a5cff>Soulpiercer</gradient>", listOf("<gray>Old look</gray>"))),
            item.replaces,
        )
        // Matching ignores colours: both looks come down to their plain words.
        assertEquals(listOf("Soulpiercer Bow", "A bow attuned to lost souls."), CustomItemService.plainLook(item.replaces[0]))
        assertEquals(listOf("Soulpiercer", "Old look"), CustomItemService.plainLook(item.replaces[1]))

        var n = 0
        fun error(replaces: String): String {
            val folder = root.resolve("case${n++}")
            pack(folder, "ns", "items:\n  bow:\n    material: BOW\n    replaces: $replaces\n")
            return assertFailsWith<ContentPackException> { loader(folder).load() }.message!!
        }
        assertContains(error("[{ name: \"Soulpiercer\" }]"), "replaces[0].lore is required")
        assertContains(error("[{ lore: [x] }]"), "replaces[0].name is required")
        assertContains(error("[{ name: a, lore: [b], color: red }]"), "replaces[0].color: unknown option")
        assertContains(error("Soulpiercer"), "replaces must be a list")
    }

    @Test
    fun `jukebox-playable is on by default and can be switched off, for discs no jukebox should play`(@TempDir root: Path) {
        pack(root, "ns", "items:\n  record: { material: MUSIC_DISC_5 }\n  mystery: { material: MUSIC_DISC_5, jukebox-playable: false }\n", "t")
        val items = loader(root).load().single().items.associateBy(CustomItemDefinition::key)
        assertEquals(true, items.getValue("record").jukeboxPlayable)
        assertEquals(false, items.getValue("mystery").jukeboxPlayable)
        val notBool = root.resolve("notbool")
        pack(notBool, "ns", "items:\n  bad: { material: MUSIC_DISC_5, jukebox-playable: maybe }\n", "t")
        assertContains(assertFailsWith<ContentPackException> { loader(notBool).load() }.message!!, "jukebox-playable must be true or false")
    }

    @Test
    fun `hide-attributes is read, off by default, and its misspellings get a hint`(@TempDir root: Path) {
        pack(root, "ns", "items:\n  shown: { material: NETHERITE_HELMET, texture: t }\n  hidden: { material: NETHERITE_HELMET, texture: t, hide-attributes: true }\n", "t")
        val items = loader(root).load().single().items.associateBy(CustomItemDefinition::key)
        assertEquals(false, items.getValue("shown").hideAttributes)
        assertEquals(true, items.getValue("hidden").hideAttributes)
        val typo = root.resolve("typo")
        pack(typo, "ns", "items:\n  bad: { material: NETHERITE_HELMET, texture: t, hide_attributes: true }\n", "t")
        assertContains(assertFailsWith<ContentPackException> { loader(typo).load() }.message!!, "did you mean hide-attributes?")
        val notBool = root.resolve("notbool")
        pack(notBool, "ns", "items:\n  bad: { material: NETHERITE_HELMET, texture: t, hide-attributes: maybe }\n", "t")
        assertContains(assertFailsWith<ContentPackException> { loader(notBool).load() }.message!!, "hide-attributes must be true or false")
    }

    @Test
    fun `set bonus messages show the set name`() {
        val plain = PlainTextComponentSerializer.plainText()
        assertEquals("Set bonus active: Plate", plain.serialize(Messages.setBonus(true, net.kyori.adventure.text.Component.text("Plate"))))
        assertEquals("Set bonus lost: Plate", plain.serialize(Messages.setBonus(false, net.kyori.adventure.text.Component.text("Plate"))))
    }

    // ------------------------------------------------------------------ equip sounds

    private val platinumLayer2 = "            layer-2: armor/platinum_layer_2\n"

    private fun platinumWithEquipment(contents: Path, extra: String) = pack(
        contents, "blossom_studios", platinumYaml.replace(platinumLayer2, platinumLayer2 + extra),
        "item/platinum_ingot", "item/platinum_sword", "item/platinum_helmet", "armor/platinum_layer_1", "armor/platinum_layer_2",
    )

    @Test
    fun `equipment sound and caption give the pieces a captioned equip sound in the pack`(@TempDir contents: Path) {
        platinumWithEquipment(contents, "            sound: netherite\n            caption: Platinum armor clanks\n")
        val packs = loader(contents).load()
        val equipment = packs.single().equipment.single()
        assertEquals("minecraft:item.armor.equip_netherite", equipment.sound)
        assertEquals("Platinum armor clanks", equipment.caption)
        assertEquals("blossom_studios:item.armor.equip.platinum", packs.single().items.single { it.key == "platinum_helmet" }.equipSound)
        assertEquals(null, packs.single().items.single { it.key == "platinum_sword" }.equipSound)

        val files = ResourcePackBuilder.entries(packs).mapValues { String(it.value, StandardCharsets.UTF_8) }
        assertEquals(
            """{"item.armor.equip.platinum":{"sounds":[{"name":"minecraft:item.armor.equip_netherite","type":"event"}],""" +
                """"subtitle":"subtitles.blossom_studios.item.armor.equip.platinum"}}""",
            files["assets/blossom_studios/sounds.json"],
        )
        assertEquals(
            """{"subtitles.blossom_studios.item.armor.equip.platinum":"Platinum armor clanks"}""",
            files["assets/blossom_studios/lang/en_us.json"],
        )
    }

    @Test
    fun `equipment sound without a caption plays that sound directly and adds no pack files`(@TempDir contents: Path) {
        platinumWithEquipment(contents, "            sound: minecraft:item.armor.equip_iron\n")
        val packs = loader(contents).load()
        assertEquals("minecraft:item.armor.equip_iron", packs.single().items.single { it.key == "platinum_helmet" }.equipSound)
        val files = ResourcePackBuilder.entries(packs)
        assertTrue("assets/blossom_studios/sounds.json" !in files && "assets/blossom_studios/lang/en_us.json" !in files)
    }

    @Test
    fun `bad equipment sound options are errors`(@TempDir contents: Path) {
        fun error(extra: String): String {
            platinumWithEquipment(contents, extra)
            return assertFailsWith<ContentPackException> { loader(contents).load() }.message!!
        }
        assertContains(error("            caption: Clank\n"), "caption needs a sound")
        assertContains(error("            sound: \"Not A Sound!\"\n"), "sound must be one of")
        assertContains(error("            sounds: iron\n"), "unknown option")
    }

    // ------------------------------------------------------------------ repair-with

    private fun platinumWithRepair(contents: Path, helmetExtra: String) = pack(
        contents, "blossom_studios", platinumYaml.replace("            max-durability: 468\n", "            max-durability: 468\n$helmetExtra"),
        "item/platinum_ingot", "item/platinum_sword", "item/platinum_helmet", "armor/platinum_layer_1", "armor/platinum_layer_2",
    )

    @Test
    fun `repair-with takes a custom item or a vanilla material`(@TempDir contents: Path) {
        platinumWithRepair(contents, "            repair-with: blossom_studios:platinum_ingot\n")
        assertEquals("blossom_studios:platinum_ingot", loader(contents).load().single().items.single { it.key == "platinum_helmet" }.repairWith)
        platinumWithRepair(contents, "            repair-with: platinum_ingot\n") // same pack, no namespace
        assertEquals("blossom_studios:platinum_ingot", loader(contents).load().single().items.single { it.key == "platinum_helmet" }.repairWith)

        platinumWithRepair(contents, "            repair-with: IRON_INGOT\n")
        val items = loader(contents).load().single().items
        assertEquals("minecraft:iron_ingot", items.single { it.key == "platinum_helmet" }.repairWith)
        assertEquals(null, items.single { it.key == "platinum_sword" }.repairWith)
    }

    @Test
    fun `bad repair-with values are errors`(@TempDir contents: Path) {
        fun error(extra: String): String {
            platinumWithRepair(contents, extra)
            return assertFailsWith<ContentPackException> { loader(contents).load() }.message!!
        }
        assertContains(error("            repair-with: blossom_studios:missing_ingot\n"), "repair-with: unknown custom item 'blossom_studios:missing_ingot'")
        // A bare name that is no material means an item from the same pack.
        assertContains(error("            repair-with: not_a_material\n"), "repair-with: unknown custom item 'blossom_studios:not_a_material'")
        assertContains(error("            repair-with: minecraft:not_a_material\n"), "repair-with: unknown item 'minecraft:not_a_material'")
        assertContains(error("            repair: iron_ingot\n"), "did you mean repair-with?")
    }

    // ------------------------------------------------------------------ vanilla look: no texture, trim, color, glow

    private val trimPatterns = setOf("tide", "rib", "ward", "flow")
    private val trimMaterials = setOf("lapis", "quartz", "gold")

    private fun looksLoader(contents: Path) = ContentPackLoader(
        contents,
        enchantmentExists = { true },
        attributeExists = { true },
        trimPatternExists = { it.namespace == "minecraft" && it.key in trimPatterns },
        trimMaterialExists = { it.namespace == "minecraft" && it.key in trimMaterials },
    )

    @Test
    fun `an item without a texture keeps the vanilla look and can have a trim, dye and glow`(@TempDir contents: Path) {
        pack(
            contents, "sets",
            """
            items:
              tide_helmet:
                material: IRON_HELMET
                trim: { pattern: tide, material: lapis }
                glow: true
                prior-work: 2
              rage_boots:
                material: LEATHER_BOOTS
                color: "#7a1212"
                trim: { pattern: minecraft:rib, material: quartz }
            """,
        )
        val packs = looksLoader(contents).load()
        val helmet = packs.single().items.single { it.key == "tide_helmet" }
        assertEquals(null, helmet.texture)
        assertEquals(TrimSpec(NamespacedKey.minecraft("tide"), NamespacedKey.minecraft("lapis")), helmet.trim)
        assertTrue(helmet.glow)
        assertEquals(2, helmet.priorWork)
        assertEquals(0, packs.single().items.single { it.key == "rage_boots" }.priorWork)
        val boots = packs.single().items.single { it.key == "rage_boots" }
        assertEquals(0x7a1212, boots.dyeColor)
        assertEquals(NamespacedKey.minecraft("rib"), boots.trim?.pattern)
        // No icon of its own: nothing for these items in the resource pack.
        assertTrue(ResourcePackBuilder.entries(packs).keys.none { it.contains("tide_helmet") || it.contains("rage_boots") })
    }

    @Test
    fun `bad trim, color and glow values are errors`(@TempDir contents: Path) {
        fun error(item: String): String {
            pack(contents, "sets", "items:\n  a:\n$item")
            return assertFailsWith<ContentPackException> { looksLoader(contents).load() }.message!!
        }
        assertContains(error("    material: IRON_HELMET\n    trim: { pattern: snout, material: lapis }\n"), "unknown trim pattern 'minecraft:snout'")
        assertContains(error("    material: IRON_HELMET\n    trim: { pattern: tide, material: emerald }\n"), "unknown trim material 'minecraft:emerald'")
        assertContains(error("    material: IRON_HELMET\n    trim: { pattern: tide }\n"), "trim.material is required")
        assertContains(error("    material: IRON_SWORD\n    trim: { pattern: tide, material: lapis }\n"), "only armour can have a trim")
        assertContains(error("    material: IRON_HELMET\n    color: \"#ff0000\"\n"), "only leather armour can be dyed")
        assertContains(error("    material: LEATHER_HELMET\n    color: red\n"), "must be a hex colour")
        assertContains(error("    material: IRON_HELMET\n    glow: yes please\n"), "glow must be true or false")
        assertContains(error("    material: IRON_HELMET\n    glint: true\n"), "did you mean glow?")
        assertContains(error("    material: IRON_HELMET\n    prior-work: 9\n"), "prior-work must be 0 to 5")
        assertContains(error("    material: IRON_HELMET\n    repair-cost: 3\n"), "did you mean prior-work?")
    }

    // ------------------------------------------------------------------ model-file (Blockbench)

    /** A Blockbench-style export: two texture slots (one with a Windows-ish path and capitals), elements, display. */
    private val blockbenchModel = """
        {
          "credit": "Made with Blockbench",
          "texture_size": [32, 32],
          "textures": {
            "0": "item/Staff Head",
            "particle": "staff_handle",
            "1": "#0",
            "2": "minecraft:block/stone",
            "3": "block/oak_planks"
          },
          "elements": [{ "from": [7, 0, 7], "to": [9, 16, 9], "faces": { "north": { "uv": [0, 0, 2, 16], "texture": "#0" } } }],
          "display": { "firstperson_righthand": { "rotation": [0, 45, 0], "scale": [0.8, 0.8, 0.8] } }
        }
    """.trimIndent()

    private fun staffPack(contents: Path, itemExtra: String = "    model-file: models/weapons/staff.json\n", model: String = blockbenchModel): Path {
        val folder = pack(contents, "shop", "items:\n  magic_staff:\n    name: Magic Staff\n    material: STICK\n$itemExtra")
        write(folder, "models/weapons/staff.json", model)
        write(folder, "models/weapons/Staff Head.png", "png:head")
        write(folder, "models/weapons/Staff Head.png.mcmeta", """{"animation":{}}""")
        write(folder, "textures/staff_handle.png", "png:handle")
        return folder
    }

    @Test
    fun `model-file puts the Blockbench model in the pack with its textures copied and re-pointed`(@TempDir contents: Path) {
        staffPack(contents)
        val packs = loader(contents).load()
        val staff = packs.single().items.single()
        assertEquals("weapons/staff", staff.modelFile)
        assertNull(staff.texture)
        assertTrue(staff.hasOwnModel, "a model-file item gets its own item_model")
        val files = ResourcePackBuilder.entries(packs)
        assertEquals(
            """{"model":{"type":"minecraft:model","model":"shop:item/magic_staff"}}""",
            String(files.getValue("assets/shop/items/magic_staff.json"), StandardCharsets.UTF_8),
        )
        val model = com.google.gson.JsonParser.parseString(String(files.getValue("assets/shop/models/item/magic_staff.json"), StandardCharsets.UTF_8)).asJsonObject
        val textures = model.getAsJsonObject("textures")
        assertEquals("shop:block/models/magic_staff/staff_head", textures["0"].asString)
        assertEquals("shop:block/models/magic_staff/staff_handle", textures["particle"].asString)
        assertEquals("#0", textures["1"].asString, "slot references stay")
        assertEquals("minecraft:block/stone", textures["2"].asString, "vanilla textures stay")
        assertEquals("block/oak_planks", textures["3"].asString, "vanilla paths stay")
        assertEquals(0.8, model.getAsJsonObject("display").getAsJsonObject("firstperson_righthand").getAsJsonArray("scale")[0].asDouble)
        assertEquals(1, model.getAsJsonArray("elements").size())
        assertEquals("png:head", String(files.getValue("assets/shop/textures/block/models/magic_staff/staff_head.png"), StandardCharsets.UTF_8))
        assertTrue("assets/shop/textures/block/models/magic_staff/staff_head.png.mcmeta" in files, "the animation file comes along")
        assertEquals("png:handle", String(files.getValue("assets/shop/textures/block/models/magic_staff/staff_handle.png"), StandardCharsets.UTF_8))
        // Nothing is generated from a flat texture for it.
        assertTrue(files.keys.none { it.startsWith("assets/shop/textures/item/magic_staff") }, files.keys.toString())
    }

    @Test
    fun `model-file problems are reported clearly`(@TempDir root: Path) {
        var n = 0
        fun error(itemExtra: String, model: String = blockbenchModel, setup: (Path) -> Unit = {}): String {
            val contents = root.resolve("case${n++}")
            setup(staffPack(contents, itemExtra, model))
            return assertFailsWith<ContentPackException> { loader(contents).load() }.message.orEmpty()
        }
        assertContains(error("    model-file: weapons/staff\n    texture: item/staff\n"), "either texture")
        assertContains(error("    model-file: weapons/staff\n    model: handheld\n"), "model has no effect with model-file")
        assertContains(error("    model-file: weapons/missing\n"), "models/weapons/missing.json not found")
        assertContains(error("    model-file: staff.bbmodel\n"), "Export Java Block/Item Model")
        assertContains(error("    model-file: ../escape\n"), "invalid model path")
        assertContains(error("    model-file: weapons/staff\n", model = "{ not json"), "not valid JSON")
        assertContains(error("    model-file: weapons/staff\n", model = """{"meta":{"format_version":"4.10"}}"""), "Export Java Block/Item Model")
        assertContains(
            error("    model-file: weapons/staff\n", model = """{"textures":{"0":"lost_texture"},"elements":[]}"""),
            "uses texture \"lost_texture\", but lost_texture.png is not next to the model",
        )
        assertContains(error("    blockbench: weapons/staff\n"), "did you mean model-file?")
        assertContains(
            error("    model-file: weapons/staff\n", model = """{"textures":{"0":"minecraft:block/stone","1":"minecraft:item/stick"},"elements":[]}"""),
            "mixes the two atlases",
        )
    }

    @Test
    fun `a model's own textures share the atlas of the vanilla textures it uses`(@TempDir contents: Path) {
        // 26.x draws an item model from one atlas only: block textures beside an item-atlas texture make it a missing model.
        fun ownTexture(model: String): String {
            val dir = Files.createTempDirectory(contents, "case")
            val packs = loader(dir.also { staffPack(it, model = model) }).load()
            val json = String(ResourcePackBuilder.entries(packs).getValue("assets/shop/models/item/magic_staff.json"), StandardCharsets.UTF_8)
            return com.google.gson.JsonParser.parseString(json).asJsonObject.getAsJsonObject("textures")["0"].asString
        }
        assertEquals("shop:item/models/magic_staff/staff_head", ownTexture("""{"textures":{"0":"Staff Head"},"elements":[]}"""))
        assertEquals("shop:item/models/magic_staff/staff_head", ownTexture("""{"textures":{"0":"Staff Head","1":"minecraft:item/stick"},"elements":[]}"""))
        assertEquals("shop:block/models/magic_staff/staff_head", ownTexture("""{"textures":{"0":"Staff Head","p":"minecraft:block/gold_block"},"elements":[]}"""))
    }
}
