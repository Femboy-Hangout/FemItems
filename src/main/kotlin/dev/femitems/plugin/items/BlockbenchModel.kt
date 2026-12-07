package dev.femitems.plugin.items

import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import java.util.TreeMap

/**
 * `model-file:` support for Blockbench "Java Block/Item" model exports (`.json`), dropped into a content pack's
 * `models/` folder together with their texture PNGs.
 *
 * The model goes into the pack as the item's own model (`assets/<ns>/models/item/<id>.json`), unchanged apart
 * from its `textures`: every texture Blockbench wrote that is found in the pack is copied to
 * `assets/<ns>/textures/item/models/<id>/<name>.png` (with its `.png.mcmeta`, for animated textures) and the
 * reference is rewritten to match. So it doesn't matter where Blockbench thought the texture was saved.
 * `display` (how it is held, worn on the head, shown in the GUI), `elements`, `gui_light` and so on are kept.
 *
 * A texture is looked up, by the path Blockbench wrote and then by its file name alone, next to the model, in
 * `models/` and in `textures/`. A namespaced texture of another namespace (`minecraft:block/stone`) or a vanilla
 * path (`block/stone`) that isn't in the pack is left alone, so models can use vanilla textures.
 *
 * Since 26.x block and item textures sit on separate atlases, and the client refuses an item model whose
 * textures come from both ("Multiple atlases used in model") and draws it as a missing model. So when the model
 * also uses vanilla block textures (`minecraft:block/...`), its own textures go to `textures/block/models/<id>/`
 * instead, on the block atlas with them. A model using vanilla block and item textures together can't work.
 */
object BlockbenchModel {
    /** The rewritten model JSON plus the texture files it needs, as pack path -> bytes. */
    class Converted(val json: ByteArray, val files: Map<String, ByteArray>)

    private val gson = Gson()
    private val INVALID = Regex("[^a-z0-9_.-]")

    /** @throws IllegalArgumentException with a message fit for the admin when the model can't be used. */
    fun convert(pack: ContentPack, item: CustomItemDefinition): Converted {
        val modelFile = requireNotNull(item.modelFile) { "${item.id} has no model-file" }
        val path = pack.modelPath(modelFile)
        val text = Files.readString(path, StandardCharsets.UTF_8)
        val root: JsonElement = try {
            JsonParser.parseString(text)
        } catch (e: JsonParseException) {
            throw IllegalArgumentException("models/$modelFile.json is not valid JSON (${e.cause?.message ?: e.message})")
        }
        require(root is JsonObject && (root.has("elements") || root.has("parent"))) {
            "models/$modelFile.json is not a Java item model; in Blockbench use File > Export > Export Java Block/Item Model"
        }
        val ns = pack.namespace
        val files = TreeMap<String, ByteArray>()
        val textures = root.get("textures")
        if (textures != null) {
            require(textures is JsonObject) { "models/$modelFile.json: \"textures\" must be an object" }
            val modelsFolder = pack.folder.resolve("models")
            val searchIn = listOf(path.parent, modelsFolder, pack.folder.resolve("textures")).distinct()
            // First where each texture comes from: a PNG in the pack (copied), or kept as written (vanilla's).
            val own = LinkedHashMap<String, Path>()
            val kept = ArrayList<String>()
            for ((slot, value) in textures.entrySet().toList()) {
                val raw = (value as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.asString
                    ?: throw IllegalArgumentException("models/$modelFile.json: texture \"$slot\" must be a text path")
                if (raw.startsWith("#")) continue // points at another texture slot of the same model
                val namespace = raw.substringBefore(':', "").lowercase(Locale.ROOT)
                val name = raw.substringAfter(':').replace('\\', '/').trim('/').removeSuffix(".png")
                if (namespace.isNotEmpty() && namespace != ns) { kept += name; continue } // another pack's or vanilla's
                val baseName = name.substringAfterLast('/')
                val found = searchIn.flatMap { folder -> listOf(folder.resolve("$name.png"), folder.resolve("$baseName.png")) }
                    .firstOrNull { safeInside(it, pack.folder) && Files.isRegularFile(it) }
                if (found == null) {
                    // A vanilla path (block/stone, item/stick) is fine; a bare name has nowhere else to come from.
                    if ('/' in name && namespace.isEmpty()) { kept += name; continue }
                    throw IllegalArgumentException(
                        "models/$modelFile.json uses texture \"$raw\", but $baseName.png is not next to the model, in models/ or in textures/",
                    )
                }
                own[slot] = found
            }
            val folder = atlasFolder(kept, modelFile)
            for ((slot, found) in own) {
                val target = "$folder/models/${item.key}/${cleanName(found.fileName.toString().removeSuffix(".png"))}"
                files["assets/$ns/textures/$target.png"] = Files.readAllBytes(found)
                val animation = found.resolveSibling("${found.fileName}.mcmeta")
                if (Files.isRegularFile(animation)) files["assets/$ns/textures/$target.png.mcmeta"] = Files.readAllBytes(animation)
                textures.add(slot, JsonPrimitive("$ns:$target"))
            }
        }
        return Converted(gson.toJson(root).toByteArray(StandardCharsets.UTF_8), files)
    }

    /**
     * Where the model's own textures go: `block` when it also uses vanilla block textures (one atlas per model),
     * else `item`. [kept] are the texture paths left as written (vanilla's or another pack's).
     */
    private fun atlasFolder(kept: List<String>, modelFile: String): String {
        val usesBlock = kept.any { it.startsWith("block/") }
        val usesItem = kept.any { it.startsWith("item/") }
        require(!(usesBlock && usesItem)) {
            "models/$modelFile.json uses both block textures and item textures; Minecraft can't draw an item model " +
                "that mixes the two atlases. Use only block/ or only item/ textures (or copy the PNGs next to the model)"
        }
        return if (usesBlock) "block" else "item"
    }

    /** Resource paths are lowercase a-z, 0-9, `_ . -`; Blockbench keeps whatever the PNG was called. */
    private fun cleanName(name: String): String = name.lowercase(Locale.ROOT).replace(INVALID, "_").ifEmpty { "texture" }

    private fun safeInside(file: Path, folder: Path): Boolean = file.normalize().startsWith(folder.normalize())
}
