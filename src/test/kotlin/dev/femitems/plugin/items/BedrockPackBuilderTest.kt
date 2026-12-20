package dev.femitems.plugin.items

import com.google.gson.JsonParser
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayInputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipInputStream
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class BedrockPackBuilderTest {
    private fun loader(contents: Path) = ContentPackLoader(contents, enchantmentExists = { true }, attributeExists = { true })

    private fun write(root: Path, path: String, text: String) {
        val file = root.resolve(path)
        Files.createDirectories(file.parent)
        Files.writeString(file, text)
    }

    private fun contents(root: Path): Path {
        val contents = root.resolve("contents")
        write(
            contents, "shop/items.yml",
            """
            items:
              ruby_sword:
                name: "&cRuby Sword"
                material: NETHERITE_SWORD
                texture: item/ruby_sword
              ruby:
                name: "<gradient:#f00:#a00>Ruby</gradient>"
                material: PAPER
                texture: item/ruby
              ruby_helmet:
                name: "Ruby Helmet"
                material: NETHERITE_HELMET
                texture: item/ruby_helmet
              ruby_bow:
                name: "Ruby Bow"
                material: BOW
                texture: item/ruby_bow
              plain_stick:
                name: "Just a stick"
                material: STICK
            """.trimIndent() + "\n",
        )
        for (texture in listOf("ruby_sword", "ruby", "ruby_helmet", "ruby_bow")) write(contents, "shop/textures/item/$texture.png", "png:$texture")
        return contents
    }

    private fun unzip(bytes: ByteArray): Map<String, String> {
        val files = LinkedHashMap<String, String>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                files[entry.name] = String(zip.readAllBytes(), StandardCharsets.UTF_8)
            }
        }
        return files
    }

    @Test
    fun `weapons and plain items get a Bedrock icon and a Geyser mapping on their item_model`(@TempDir root: Path) {
        val packs = loader(contents(root)).load()
        val built = BedrockPackBuilder.build(packs) { it.replace(Regex("&.|<[^>]+>"), "") }
        assertEquals(listOf("shop:ruby_sword", "shop:ruby"), built.mapped)
        assertEquals(setOf("shop:ruby_helmet", "shop:ruby_bow"), built.skipped.keys, "armour and bows keep their vanilla look")

        val files = unzip(built.pack)
        assertEquals("png:ruby_sword", files["textures/femitems/shop/item/ruby_sword.png"])
        val atlas = JsonParser.parseString(files.getValue("textures/item_texture.json")).asJsonObject
        assertEquals("atlas.items", atlas.get("texture_name").asString)
        assertEquals(
            "textures/femitems/shop/item/ruby_sword",
            atlas.getAsJsonObject("texture_data").getAsJsonObject("shop_ruby_sword").get("textures").asString,
        )
        assertFalse(files.keys.any { "helmet" in it || "bow" in it })

        val manifest = JsonParser.parseString(files.getValue("manifest.json")).asJsonObject
        assertEquals(BedrockPackBuilder.HEADER_UUID.toString(), manifest.getAsJsonObject("header").get("uuid").asString)
        assertEquals("resources", manifest.getAsJsonArray("modules")[0].asJsonObject.get("type").asString)

        val mappings = JsonParser.parseString(String(built.mappings, StandardCharsets.UTF_8)).asJsonObject
        assertEquals(2, mappings.get("format_version").asInt)
        val sword = mappings.getAsJsonObject("items").getAsJsonArray("minecraft:netherite_sword")[0].asJsonObject
        assertEquals("shop:ruby_sword", sword.get("model").asString)
        assertEquals("femitems:shop_ruby_sword", sword.get("bedrock_identifier").asString)
        assertEquals("Ruby Sword", sword.get("display_name").asString)
        assertEquals("shop_ruby_sword", sword.getAsJsonObject("bedrock_options").get("icon").asString)
        assertTrue(sword.getAsJsonObject("bedrock_options").get("display_handheld").asBoolean)
        val paper = mappings.getAsJsonObject("items").getAsJsonArray("minecraft:paper")[0].asJsonObject
        assertEquals("Ruby", paper.get("display_name").asString)
        assertFalse(paper.getAsJsonObject("bedrock_options").has("display_handheld"))
    }

    @Test
    fun `replaced music disc songs become Bedrock record sounds with their text`(@TempDir root: Path) {
        val include = root.resolve("include")
        write(include, "assets/minecraft/sounds/records/pigstep.ogg", "ogg-bytes")
        write(include, "assets/minecraft/sounds.json", """{"music_disc.pigstep":{"sounds":[{"name":"records/pigstep","stream":true,"volume":1}]},"block.note":{"sounds":["x"]}}""")
        write(include, "assets/minecraft/lang/en_us.json", """{"item.minecraft.music_disc_pigstep.desc":"Steve - Lava Chicken"}""")
        val built = BedrockPackBuilder.build(emptyList(), IncludedFiles.load(include))
        assertEquals(listOf("record.pigstep"), built.records)

        val files = unzip(built.pack)
        assertEquals("ogg-bytes", files["sounds/femitems/minecraft/records/pigstep.ogg"])
        val record = JsonParser.parseString(files.getValue("sounds/sound_definitions.json")).asJsonObject
            .getAsJsonObject("sound_definitions").getAsJsonObject("record.pigstep")
        assertEquals("record", record.get("category").asString)
        assertEquals("sounds/femitems/minecraft/records/pigstep", record.getAsJsonArray("sounds")[0].asJsonObject.get("name").asString)
        assertEquals("item.record_pigstep.desc=Steve - Lava Chicken\n", files["texts/en_US.lang"])
    }

    @Test
    fun `the same content gives the same pack, changed content a new manifest version`(@TempDir root: Path) {
        val contents = contents(root)
        val first = BedrockPackBuilder.build(loader(contents).load())
        assertEquals(first.sha1, BedrockPackBuilder.build(loader(contents).load()).sha1)

        write(contents, "shop/textures/item/ruby.png", "png:ruby-v2")
        val changed = BedrockPackBuilder.build(loader(contents).load())
        assertNotEquals(first.sha1, changed.sha1)
        fun version(built: BuiltBedrockPack) =
            JsonParser.parseString(unzip(built.pack).getValue("manifest.json")).asJsonObject.getAsJsonObject("header").get("version").toString()
        assertNotEquals(version(first), version(changed), "Bedrock clients cache packs by version")
    }
}
