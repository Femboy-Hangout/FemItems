package dev.femitems.plugin.items

import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.bukkit.Material
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Locale
import java.util.TreeMap
import java.util.UUID

/**
 * What FemItems hands Bedrock players (through Geyser): a Bedrock resource pack ([pack], a `.mcpack`) plus the
 * Geyser custom item mappings ([mappings], format 2) that say which Java item gets which Bedrock icon.
 * FemItems is the source of truth: both are rebuilt from the content packs on every load, Geyser only reads them.
 */
class BuiltBedrockPack(
    val pack: ByteArray,
    val mappings: ByteArray,
    /** Custom item ids that got a Bedrock icon. */
    val mapped: List<String>,
    /** Custom item ids left out (they keep their base item's vanilla look on Bedrock), with the reason. */
    val skipped: Map<String, String>,
    /** Replaced music disc songs (Bedrock sound events, e.g. `record.pigstep`). */
    val records: List<String>,
) {
    val sha1: String = MessageDigest.getInstance("SHA-1").digest(pack).joinToString("") { "%02x".format(it) }
}

/**
 * Builds the Bedrock side of the FemItems pack:
 * - every custom item with a flat `texture:` whose base item behaves the same as a Bedrock custom item (weapons,
 *   tools, plain items such as paper or ingots) gets an icon in `textures/item_texture.json` and a Geyser mapping
 *   on its `item_model`, so Bedrock shows it with its own texture in the inventory and in the hand;
 * - replaced music disc songs from `resourcepack/include/` (`music_disc.<name>` in `assets/minecraft/sounds.json`)
 *   become Bedrock's `record.<name>` sounds, with the disc text from `lang/en_us.json`.
 *
 * Left out for now, keeping the vanilla look on Bedrock: Blockbench (`model-file:`) items, and items whose base
 * item does something a Bedrock custom item can't copy safely (armour and elytra are drawn on the body, bows,
 * crossbows, shields, rods, spears, food, saddles...).
 *
 * Output is deterministic; the manifest version comes from the content, so Bedrock clients download it again only
 * when something changed.
 */
object BedrockPackBuilder {
    /** Fixed ids: a new build replaces the previous FemItems pack on the client instead of adding a second one. */
    val HEADER_UUID: UUID = UUID.nameUUIDFromBytes("femitems:bedrock-pack".toByteArray())
    val MODULE_UUID: UUID = UUID.nameUUIDFromBytes("femitems:bedrock-pack:resources".toByteArray())

    /** Bedrock item ids and icon names: `femitems:<namespace>_<key>`. */
    const val BEDROCK_NAMESPACE = "femitems"

    private val gson = GsonBuilder().disableHtmlEscaping().create()

    private val TOOL_SUFFIXES = listOf("_SWORD", "_AXE", "_PICKAXE", "_SHOVEL", "_HOE")
    private val PLAIN_SUFFIXES = listOf("_INGOT", "_NUGGET", "_SHARD", "_DUST", "_SCRAP", "_DYE", "_SCUTE")
    private val PLAIN_ITEMS = setOf(
        "MACE", "PAPER", "FEATHER", "BOOK", "ENCHANTED_BOOK", "STICK", "BLAZE_ROD", "BREEZE_ROD", "NETHER_STAR",
        "DIAMOND", "EMERALD", "LAPIS_LAZULI", "QUARTZ", "COAL", "CHARCOAL", "FLINT", "LEATHER", "STRING", "BONE",
        "SLIME_BALL", "GHAST_TEAR", "PHANTOM_MEMBRANE", "PRISMARINE_CRYSTALS", "HEART_OF_THE_SEA", "NAUTILUS_SHELL",
        "RABBIT_HIDE", "GUNPOWDER", "CLAY_BALL", "BRICK", "NETHER_BRICK", "MAGMA_CREAM", "FIRE_CHARGE",
    )

    /** Why [material] keeps its vanilla look on Bedrock, or null when a Bedrock custom item behaves the same. */
    fun unsupportedReason(material: Material): String? {
        val name = material.name
        return when {
            TOOL_SUFFIXES.any(name::endsWith) || PLAIN_SUFFIXES.any(name::endsWith) || name in PLAIN_ITEMS -> null
            listOf("_HELMET", "_CHESTPLATE", "_LEGGINGS", "_BOOTS").any(name::endsWith) || name == "ELYTRA" ->
                "worn on the body (Bedrock needs a 3D attachable for that)"
            else -> "base item ${name.lowercase(Locale.ROOT)} has its own use on Bedrock"
        }
    }

    fun build(packs: List<ContentPack>, extra: IncludedFiles = IncludedFiles.EMPTY, plainName: (String) -> String = { it }): BuiltBedrockPack {
        val files = TreeMap<String, ByteArray>()
        val textureData = JsonObject()
        val mappingsByItem = TreeMap<String, JsonArray>()
        val mapped = ArrayList<String>()
        val skipped = LinkedHashMap<String, String>()
        for (pack in packs) {
            for (item in pack.items) {
                if (item.texture == null && item.modelFile == null) continue // no look of its own on Java either
                val reason = if (item.modelFile != null) "3D model (model-file), not converted yet" else unsupportedReason(item.material)
                if (reason != null) {
                    skipped[item.id] = reason
                    continue
                }
                val texture = item.texture!!
                val icon = bedrockName(item)
                val texturePath = "textures/$BEDROCK_NAMESPACE/${pack.namespace}/${ResourcePackBuilder.itemTexturePath(texture)}"
                files["$texturePath.png"] = Files.readAllBytes(pack.texturePath(texture))
                textureData.add(icon, JsonObject().apply { addProperty("textures", texturePath) })

                val definition = JsonObject()
                definition.addProperty("bedrock_identifier", "$BEDROCK_NAMESPACE:$icon")
                definition.addProperty("model", item.id)
                item.name?.let { definition.addProperty("display_name", plainName(it)) }
                definition.add("bedrock_options", JsonObject().apply {
                    addProperty("icon", icon)
                    addProperty("allow_offhand", true)
                    if (item.modelParent == ContentPackLoader.HANDHELD) addProperty("display_handheld", true)
                })
                mappingsByItem.getOrPut(item.material.key.toString()) { JsonArray() }.add(definition)
                mapped += item.id
            }
        }
        if (textureData.size() > 0) {
            files["textures/item_texture.json"] = json(JsonObject().apply {
                addProperty("resource_pack_name", BEDROCK_NAMESPACE)
                addProperty("texture_name", "atlas.items")
                add("texture_data", textureData)
            })
        }
        val records = addRecords(extra, files)

        // The manifest's version is taken from everything else, so it changes exactly when the content does.
        val digest = MessageDigest.getInstance("SHA-1")
        for ((path, data) in files) {
            digest.update(path.toByteArray(StandardCharsets.UTF_8))
            digest.update(data)
        }
        val hash = digest.digest()
        val version = JsonArray().apply {
            add(1)
            add(((hash[0].toInt() and 0xff) shl 8) or (hash[1].toInt() and 0xff))
            add(((hash[2].toInt() and 0xff) shl 8) or (hash[3].toInt() and 0xff))
        }
        files["manifest.json"] = json(JsonObject().apply {
            addProperty("format_version", 2)
            add("header", JsonObject().apply {
                addProperty("name", "FemItems")
                addProperty("description", "FemItems custom items")
                addProperty("uuid", HEADER_UUID.toString())
                add("version", version)
                add("min_engine_version", JsonArray().apply { add(1); add(21); add(0) })
            })
            add("modules", JsonArray().apply {
                add(JsonObject().apply {
                    addProperty("type", "resources")
                    addProperty("uuid", MODULE_UUID.toString())
                    add("version", version)
                })
            })
        })

        val mappings = JsonObject().apply {
            addProperty("format_version", 2)
            add("items", JsonObject().apply { for ((javaItem, definitions) in mappingsByItem) add(javaItem, definitions) })
        }
        return BuiltBedrockPack(ResourcePackBuilder.zip(files), json(mappings), mapped, skipped, records)
    }

    /** The icon name and Bedrock item id path for [item]: `<namespace>_<key>`, only `a-z 0-9 _`. */
    fun bedrockName(item: CustomItemDefinition): String =
        "${item.namespace}_${item.key}".lowercase(Locale.ROOT).replace(Regex("[^a-z0-9_]"), "_")

    /**
     * Java `music_disc.<name>` sounds from `resourcepack/include/` -> Bedrock `record.<name>`: copies the `.ogg`
     * files under `sounds/femitems/` and writes `sounds/sound_definitions.json`, plus the disc's text
     * (`item.record_<name>.desc`) from the included `lang/en_us.json`.
     */
    private fun addRecords(extra: IncludedFiles, files: MutableMap<String, ByteArray>): List<String> {
        val soundsJson = extra.files["assets/minecraft/sounds.json"] ?: return emptyList()
        val events = runCatching { JsonParser.parseString(String(soundsJson, StandardCharsets.UTF_8)).asJsonObject }.getOrNull() ?: return emptyList()
        val lang = extra.files["assets/minecraft/lang/en_us.json"]
            ?.let { runCatching { JsonParser.parseString(String(it, StandardCharsets.UTF_8)).asJsonObject }.getOrNull() }
        val definitions = JsonObject()
        val langLines = ArrayList<String>()
        for ((event, value) in events.entrySet().sortedBy { it.key }) {
            if (!event.startsWith("music_disc.")) continue
            val disc = event.removePrefix("music_disc.")
            val sounds = JsonArray()
            for (sound in value.asJsonObject.getAsJsonArray("sounds") ?: JsonArray()) {
                val (name, volume) = if (sound.isJsonPrimitive) sound.asString to 1.0
                else sound.asJsonObject.get("name").asString to (sound.asJsonObject.get("volume")?.asDouble ?: 1.0)
                val namespace = name.substringBefore(':', "minecraft")
                val path = name.substringAfter(':')
                val ogg = extra.files["assets/$namespace/sounds/$path.ogg"] ?: continue
                val target = "sounds/$BEDROCK_NAMESPACE/$namespace/$path"
                files["$target.ogg"] = ogg
                sounds.add(JsonObject().apply {
                    addProperty("name", target)
                    addProperty("stream", true)
                    addProperty("volume", volume)
                    addProperty("load_on_low_memory", true)
                })
            }
            if (sounds.isEmpty) continue
            definitions.add("record.$disc", JsonObject().apply {
                addProperty("__use_legacy_max_distance", "true")
                addProperty("category", "record")
                add("sounds", sounds)
            })
            val text = lang?.get("item.minecraft.music_disc_$disc.desc")?.asString ?: lang?.get("jukebox_song.minecraft.$disc")?.asString
            if (text != null) langLines += "item.record_$disc.desc=$text"
        }
        if (definitions.size() == 0) return emptyList()
        files["sounds/sound_definitions.json"] = json(JsonObject().apply {
            addProperty("format_version", "1.14.0")
            add("sound_definitions", definitions)
        })
        if (langLines.isNotEmpty()) {
            files["texts/en_US.lang"] = (langLines.joinToString("\n") + "\n").toByteArray(StandardCharsets.UTF_8)
            files["texts/languages.json"] = json(JsonArray().apply { add("en_US") })
        }
        return definitions.keySet().toList()
    }

    private fun json(element: com.google.gson.JsonElement): ByteArray = gson.toJson(element).toByteArray(StandardCharsets.UTF_8)
}
