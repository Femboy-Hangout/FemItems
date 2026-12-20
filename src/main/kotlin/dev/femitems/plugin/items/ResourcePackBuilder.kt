package dev.femitems.plugin.items

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.security.MessageDigest
import java.util.TreeMap
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** A built resource pack: zip bytes plus the SHA-1 clients use to verify and cache it. */
class BuiltResourcePack(val bytes: ByteArray) {
    val sha1: String = MessageDigest.getInstance("SHA-1").digest(bytes).joinToString("") { "%02x".format(it) }
    val size: Int get() = bytes.size
}

/**
 * Builds the client resource pack for all custom items (Minecraft 26.3, resource pack format 97):
 * - `assets/<ns>/items/<id>.json`      item model definition (what the `item_model` component points at)
 * - `assets/<ns>/models/item/<id>.json` flat 2D model using the item's texture
 * - `assets/<ns>/textures/item/...`    item textures (kept under `item/` so they land in the item atlas)
 * - for `model-file:` items, the Blockbench model itself as `models/item/<id>.json`, and its textures under
 *   `textures/item/models/<id>/` (`textures/block/models/<id>/` when it uses block textures; see [BlockbenchModel])
 * - `assets/<ns>/equipment/<name>.json` + `textures/entity/equipment/humanoid[_leggings]/<name>.png`
 *   for worn armour (and `.../wings/<name>.png` for an elytra).
 *
 * Output is deterministic (sorted entries, fixed timestamps), so an unchanged config keeps the same hash and
 * players are not asked to download it again.
 */
object ResourcePackBuilder {
    const val PACK_FORMAT = 97
    private const val FIXED_TIME = 315532800000L // 1980-01-01, the earliest zip timestamp

    fun build(packs: List<ContentPack>, description: String = "FemItems custom items", extra: IncludedFiles = IncludedFiles.EMPTY): BuiltResourcePack =
        BuiltResourcePack(zip(entries(packs, description, extra)))

    /** All pack files as path -> bytes; exposed for tests. [extra] files are added as-is (see [IncludedFiles]). */
    fun entries(packs: List<ContentPack>, description: String = "FemItems custom items", extra: IncludedFiles = IncludedFiles.EMPTY): Map<String, ByteArray> {
        val files = TreeMap<String, ByteArray>()
        files["pack.mcmeta"] = json(
            """{"pack":{"description":${quote(description)},"pack_format":$PACK_FORMAT,"min_format":$PACK_FORMAT,"max_format":$PACK_FORMAT}}""",
        )
        for (pack in packs) {
            val ns = pack.namespace
            for (item in pack.items) {
                if (item.modelFile != null) {
                    // A Blockbench model: used as the item's model, with its textures copied next to it.
                    val model = BlockbenchModel.convert(pack, item)
                    files["assets/$ns/items/${item.key}.json"] =
                        json("""{"model":{"type":"minecraft:model","model":${quote("$ns:item/${item.key}")}}}""")
                    files["assets/$ns/models/item/${item.key}.json"] = model.json
                    files.putAll(model.files)
                    continue
                }
                if (item.texture == null) continue // keeps its vanilla icon
                val textureRef = "$ns:${itemTexturePath(item.texture)}"
                files["assets/$ns/textures/${itemTexturePath(item.texture)}.png"] = Files.readAllBytes(pack.texturePath(item.texture))
                if (item.material == org.bukkit.Material.SHIELD) {
                    files.putAll(shield(ns, item.key, textureRef))
                    continue
                }
                if (item.material == org.bukkit.Material.BOW && bowFrames(item.texture).all { Files.isRegularFile(pack.texturePath(it)) }) {
                    for (frame in bowFrames(item.texture)) {
                        files["assets/$ns/textures/${itemTexturePath(frame)}.png"] = Files.readAllBytes(pack.texturePath(frame))
                    }
                    files.putAll(bow(ns, item.key, textureRef))
                    continue
                }
                if (item.material == org.bukkit.Material.CROSSBOW && crossbowFrames(item.texture).all { Files.isRegularFile(pack.texturePath(it)) }) {
                    for (frame in crossbowFrames(item.texture)) {
                        files["assets/$ns/textures/${itemTexturePath(frame)}.png"] = Files.readAllBytes(pack.texturePath(frame))
                    }
                    files.putAll(crossbow(ns, item.key, textureRef))
                    continue
                }
                if (item.material.name.endsWith("_SPEAR") && Files.isRegularFile(pack.texturePath(spearInHand(item.texture)))) {
                    val inHand = spearInHand(item.texture)
                    files["assets/$ns/textures/${itemTexturePath(inHand)}.png"] = Files.readAllBytes(pack.texturePath(inHand))
                    files.putAll(spear(ns, item.key, textureRef))
                    continue
                }
                if (item.material == org.bukkit.Material.FISHING_ROD && Files.isRegularFile(pack.texturePath(rodCast(item.texture)))) {
                    val cast = rodCast(item.texture)
                    files["assets/$ns/textures/${itemTexturePath(cast)}.png"] = Files.readAllBytes(pack.texturePath(cast))
                    files.putAll(fishingRod(ns, item.key, textureRef))
                    continue
                }
                files["assets/$ns/items/${item.key}.json"] =
                    json("""{"model":{"type":"minecraft:model","model":${quote("$ns:item/${item.key}")}}}""")
                val display = item.heldScale?.let { ""","display":${HeldScale.display(item.modelParent == ContentPackLoader.HANDHELD, it)}""" }.orEmpty()
                files["assets/$ns/models/item/${item.key}.json"] =
                    json("""{"parent":${quote(item.modelParent)},"textures":{"layer0":${quote(textureRef)}}$display}""")
            }
            for (equipment in pack.equipment) {
                val layers = ArrayList<String>()
                equipment.layer1?.let { layer ->
                    files["assets/$ns/textures/entity/equipment/humanoid/${equipment.key}.png"] = Files.readAllBytes(pack.texturePath(layer))
                    layers += """"humanoid":[{"texture":${quote("$ns:${equipment.key}")}}]"""
                }
                equipment.layer2?.let { layer ->
                    files["assets/$ns/textures/entity/equipment/humanoid_leggings/${equipment.key}.png"] = Files.readAllBytes(pack.texturePath(layer))
                    layers += """"humanoid_leggings":[{"texture":${quote("$ns:${equipment.key}")}}]"""
                }
                equipment.wings?.let { layer ->
                    files["assets/$ns/textures/entity/equipment/wings/${equipment.key}.png"] = Files.readAllBytes(pack.texturePath(layer))
                    layers += """"wings":[{"texture":${quote("$ns:${equipment.key}")}}]"""
                }
                files["assets/$ns/equipment/${equipment.key}.json"] = json("""{"layers":{${layers.joinToString(",")}}}""")
            }
            // Captioned equip sounds: an event of our own that plays the chosen sound, with its own subtitle.
            val captioned = pack.equipment.filter { it.caption != null && it.sound != null }
            if (captioned.isNotEmpty()) {
                fun event(e: EquipmentDefinition) = e.captionedSound.substringAfter(':')
                fun subtitle(e: EquipmentDefinition) = "subtitles.$ns.${event(e)}"
                files["assets/$ns/sounds.json"] = json(
                    captioned.joinToString(",", "{", "}") { e ->
                        """${quote(event(e))}:{"sounds":[{"name":${quote(e.sound!!)},"type":"event"}],"subtitle":${quote(subtitle(e))}}"""
                    },
                )
                files["assets/$ns/lang/en_us.json"] = json(captioned.joinToString(",", "{", "}") { e -> "${quote(subtitle(e))}:${quote(e.caption!!)}" })
            }
        }
        for ((path, data) in extra.files) {
            if (path in files) throw ContentPackException(extra.fileFor(path), "resourcepack/include/$path clashes with a file FemItems generates for custom items; rename or remove it")
            files[path] = data
        }
        return files
    }

    /** A bow's three draw frames: `<texture>_pulling_0`, `_1` and `_2`, next to its texture. */
    fun bowFrames(texture: String): List<String> = (0..2).map { "${texture}_pulling_$it" }

    /**
     * A crossbow's frames: `<texture>_pulling_0`, `_1`, `_2` while loading, then `_arrow` / `_firework` when loaded.
     */
    fun crossbowFrames(texture: String): List<String> = (0..2).map { "${texture}_pulling_$it" } + listOf("${texture}_arrow", "${texture}_firework")

    /** Like vanilla's crossbow: the loading frames while it is pulled, then the loaded look by what is in it. */
    private fun crossbow(ns: String, key: String, textureRef: String): Map<String, ByteArray> {
        fun model(name: String) = """{"type":"minecraft:model","model":${quote("$ns:item/$name")}}"""
        val files = TreeMap<String, ByteArray>()
        files["assets/$ns/items/$key.json"] = json(
            """{"model":{"type":"minecraft:condition","property":"minecraft:using_item",""" +
                """"on_false":{"type":"minecraft:select","property":"minecraft:charge_type","cases":[""" +
                """{"when":"arrow","model":${model("${key}_arrow")}},{"when":"rocket","model":${model("${key}_firework")}}],"fallback":${model(key)}},""" +
                """"on_true":{"type":"minecraft:range_dispatch","property":"minecraft:crossbow/pull",""" +
                """"entries":[{"threshold":0.58,"model":${model("${key}_pulling_1")}},{"threshold":1.0,"model":${model("${key}_pulling_2")}}],""" +
                """"fallback":${model("${key}_pulling_0")}}}}""",
        )
        files["assets/$ns/models/item/$key.json"] = json("""{"parent":"minecraft:item/crossbow","textures":{"layer0":${quote(textureRef)}}}""")
        for (suffix in listOf("pulling_0", "pulling_1", "pulling_2", "arrow", "firework")) {
            files["assets/$ns/models/item/${key}_$suffix.json"] =
                json("""{"parent":"minecraft:item/crossbow","textures":{"layer0":${quote("${textureRef}_$suffix")}}}""")
        }
        return files
    }

    /** A spear's held look (vanilla draws spears with a long in-hand texture): `<texture>_in_hand`. */
    fun spearInHand(texture: String): String = "${texture}_in_hand"

    /** Like vanilla's spears: the flat icon in menus, on the ground and in frames; the long in-hand model when held. */
    private fun spear(ns: String, key: String, textureRef: String): Map<String, ByteArray> {
        fun model(name: String) = """{"type":"minecraft:model","model":${quote("$ns:item/$name")}}"""
        return mapOf(
            "assets/$ns/items/$key.json" to json(
                """{"model":{"type":"minecraft:select","property":"minecraft:display_context",""" +
                    """"cases":[{"when":["gui","ground","fixed","on_shelf"],"model":${model(key)}}],"fallback":${model("${key}_in_hand")}},""" +
                    """"swap_animation_scale":1.95}""",
            ),
            "assets/$ns/models/item/$key.json" to json("""{"parent":"minecraft:item/generated","textures":{"layer0":${quote(textureRef)}}}"""),
            "assets/$ns/models/item/${key}_in_hand.json" to
                json("""{"parent":"minecraft:item/spear_in_hand","textures":{"layer0":${quote("${textureRef}_in_hand")}}}"""),
        )
    }

    /** A fishing rod's look while its line is out: `<texture>_cast`. */
    fun rodCast(texture: String): String = "${texture}_cast"

    /** Like vanilla's fishing rod: the cast look while the line is out. */
    private fun fishingRod(ns: String, key: String, textureRef: String): Map<String, ByteArray> {
        fun model(name: String) = """{"type":"minecraft:model","model":${quote("$ns:item/$name")}}"""
        return mapOf(
            "assets/$ns/items/$key.json" to json(
                """{"model":{"type":"minecraft:condition","property":"minecraft:fishing_rod/cast","on_false":${model(key)},"on_true":${model("${key}_cast")}}}""",
            ),
            "assets/$ns/models/item/$key.json" to json("""{"parent":"minecraft:item/handheld_rod","textures":{"layer0":${quote(textureRef)}}}"""),
            "assets/$ns/models/item/${key}_cast.json" to
                json("""{"parent":"minecraft:item/handheld_rod","textures":{"layer0":${quote("${textureRef}_cast")}}}"""),
        )
    }

    /** Like vanilla's bow: the drawn frames while it is being pulled (0.65 s and 0.9 s switch to the next one). */
    private fun bow(ns: String, key: String, textureRef: String): Map<String, ByteArray> {
        fun model(name: String) = """{"type":"minecraft:model","model":${quote("$ns:item/$name")}}"""
        val files = TreeMap<String, ByteArray>()
        files["assets/$ns/items/$key.json"] = json(
            """{"model":{"type":"minecraft:condition","property":"minecraft:using_item","on_false":${model(key)},""" +
                """"on_true":{"type":"minecraft:range_dispatch","property":"minecraft:use_duration","scale":0.05,""" +
                """"entries":[{"threshold":0.65,"model":${model("${key}_pulling_1")}},{"threshold":0.9,"model":${model("${key}_pulling_2")}}],""" +
                """"fallback":${model("${key}_pulling_0")}}}}""",
        )
        files["assets/$ns/models/item/$key.json"] = json("""{"parent":"minecraft:item/bow","textures":{"layer0":${quote(textureRef)}}}""")
        for (i in 0..2) {
            files["assets/$ns/models/item/${key}_pulling_$i.json"] =
                json("""{"parent":"minecraft:item/bow","textures":{"layer0":${quote("${textureRef}_pulling_$i")}}}""")
        }
        return files
    }

    /**
     * A shield: the texture is a 64x64 sheet in vanilla's shield layout (`entity/shield/base.png`). Vanilla draws
     * shields with a fixed texture, so this rebuilds the same board and handle as a normal model (in the shield
     * model's own coordinates, flipped like vanilla does) with vanilla's held and blocking poses.
     */
    private fun shield(ns: String, key: String, textureRef: String): Map<String, ByteArray> {
        // UVs are in 1/4 of the 64 px sheet; v runs bottom to top because the model is flipped upside down.
        fun box(from: String, to: String, faces: Map<String, String>) =
            """{"from":[$from],"to":[$to],"faces":{${faces.entries.joinToString(",") { (face, uv) -> """"$face":{"uv":[$uv],"texture":"#shield"}""" }}}}"""
        val elements = listOf(
            box("-6,-11,-2", "6,11,-1", mapOf(
                "north" to "0.25,5.75,3.25,0.25", "south" to "3.5,5.75,6.5,0.25",
                "west" to "0,5.75,0.25,0.25", "east" to "3.25,5.75,3.5,0.25",
                "up" to "3.25,0,6.25,0.25", "down" to "0.25,0,3.25,0.25",
            )),
            box("-1,-3,-1", "1,3,5", mapOf(
                "north" to "8,3,8.5,1.5", "south" to "10,3,10.5,1.5",
                "west" to "6.5,3,8,1.5", "east" to "8.5,3,10,1.5",
                "up" to "8.5,0,9,1.5", "down" to "8,0,8.5,1.5",
            )),
        ).joinToString(",", "[", "]")
        fun pose(rotation: String, translation: String, scale: String) = """{"rotation":[$rotation],"translation":[$translation],"scale":[$scale]}"""
        val gui = pose("15,-25,-5", "2,3,0", "0.65,0.65,0.65")
        val held = mapOf(
            "thirdperson_righthand" to pose("0,90,0", "10,6,-4", "1,1,1"),
            "thirdperson_lefthand" to pose("0,90,0", "10,6,12", "1,1,1"),
            "firstperson_righthand" to pose("0,180,5", "-10,1.75,-10", "1.25,1.25,1.25"),
            "firstperson_lefthand" to pose("0,180,5", "10,0,-10", "1.25,1.25,1.25"),
            "gui" to gui,
            "fixed" to pose("0,180,0", "-4.5,4.5,-5", "0.55,0.55,0.55"),
            "on_shelf" to pose("0,0,0", "11,18.5,8.7", "1.4,1.4,1.4"),
            "ground" to pose("0,0,0", "2,4,2", "0.25,0.25,0.25"),
        )
        val blocking = mapOf(
            "thirdperson_righthand" to pose("45,155,0", "-3.49,11,-2", "1,1,1"),
            "thirdperson_lefthand" to pose("45,155,0", "11.51,7,2.5", "1,1,1"),
            "firstperson_righthand" to pose("0,180,-5", "-15,3.25,-11", "1.25,1.25,1.25"),
            "firstperson_lefthand" to pose("0,180,-5", "5,5,-11", "1.25,1.25,1.25"),
            "gui" to gui,
        )
        fun model(display: Map<String, String>) = json(
            """{"gui_light":"front","textures":{"shield":${quote(textureRef)},"particle":${quote(textureRef)}},"elements":$elements,""" +
                """"display":{${display.entries.joinToString(",") { (k, v) -> "${quote(k)}:$v" }}}}""",
        )
        fun ref(name: String) = """{"type":"minecraft:model","model":${quote("$ns:item/$name")}}"""
        return mapOf(
            "assets/$ns/items/$key.json" to json(
                """{"model":{"type":"minecraft:condition","property":"minecraft:using_item","on_false":${ref(key)},"on_true":${ref("${key}_blocking")},""" +
                    """"transformation":{"left_rotation":[0,0,0,1],"right_rotation":[0,0,0,1],"scale":[1,-1,-1],"translation":[0,0,0]}}}""",
            ),
            "assets/$ns/models/item/$key.json" to model(held),
            "assets/$ns/models/item/${key}_blocking.json" to model(blocking),
        )
    }

    /** Item textures must live under `textures/item/` to be stitched into the item atlas. */
    fun itemTexturePath(texture: String): String = if (texture.startsWith("item/")) texture else "item/$texture"

    /** Deterministic zip of [files] (also used for the Bedrock `.mcpack`, see [BedrockPackBuilder]). */
    internal fun zip(files: Map<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((path, data) in files) {
                val entry = ZipEntry(path)
                entry.time = FIXED_TIME
                zip.putNextEntry(entry)
                zip.write(data)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun json(text: String): ByteArray = text.toByteArray(StandardCharsets.UTF_8)

    fun quote(value: String): String = buildString {
        append('"')
        for (c in value) {
            when (c) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (c < ' ') append("\\u%04x".format(c.code)) else append(c)
            }
        }
        append('"')
    }
}

/**
 * Raw resource pack files from `resourcepack/include/` (e.g. music disc sounds, `sounds.json`, lang
 * overrides), added unchanged to every pack FemItems builds. Only an `assets/...` tree is used: the pack's
 * own `pack.mcmeta`/`pack.png` and anything else at the top level are ignored and listed in [ignored].
 */
class IncludedFiles(val folder: Path?, val files: Map<String, ByteArray>, val ignored: List<String>) {
    val size: Long get() = files.values.sumOf { it.size.toLong() }

    /** Errors point at the include folder (not a binary file the error-line lookup would try to read). */
    fun fileFor(@Suppress("UNUSED_PARAMETER") path: String): File = folder?.toFile() ?: File("resourcepack/include")

    companion object {
        val EMPTY = IncludedFiles(null, emptyMap(), emptyList())

        /** The client refuses server packs larger than this. */
        const val MAX_TOTAL_BYTES = 250L * 1024 * 1024
        private val ASSET_PATH = Regex("assets/[a-z0-9_.-]+/[a-z0-9_./-]+")

        /** Reads [folder] (missing = nothing included). Throws [ContentPackException] for unusable files. */
        fun load(folder: Path): IncludedFiles {
            if (!Files.isDirectory(folder)) return EMPTY
            val files = TreeMap<String, ByteArray>()
            val ignored = ArrayList<String>()
            var total = 0L
            val paths = Files.walk(folder).use { stream ->
                stream.filter { Files.isRegularFile(it, LinkOption.NOFOLLOW_LINKS) }.sorted().toList()
            }
            for (path in paths) {
                val relative = folder.relativize(path).joinToString("/") { it.toString() }
                if (!relative.startsWith("assets/")) {
                    ignored += relative
                    continue
                }
                if (!ASSET_PATH.matches(relative) || relative.split('/').any { it == ".." || it == "." || it.isEmpty() }) {
                    throw ContentPackException(
                        folder.toFile(),
                        "resourcepack/include/$relative: Minecraft only loads lowercase paths (a-z, 0-9, _ . - /); rename it",
                    )
                }
                total += Files.size(path)
                if (total > MAX_TOTAL_BYTES) {
                    throw ContentPackException(folder.toFile(), "resourcepack/include is larger than 250 MB, which clients refuse to download")
                }
                files[relative] = Files.readAllBytes(path)
            }
            return IncludedFiles(folder, files, ignored)
        }
    }
}

/**
 * `held-scale`: the item drawn bigger in the hands. Display poses scale around the model's centre, so each pose
 * also moves by how far the grip (the bottom-left of a sword or tool texture) would drift, keeping it in the hand.
 * The base poses are vanilla's `item/handheld` (or `item/generated`) ones.
 */
object HeldScale {
    private class Pose(val rotation: DoubleArray, val translation: DoubleArray, val scale: Double, val leftHand: Boolean)

    private fun pose(rx: Double, ry: Double, rz: Double, tx: Double, ty: Double, tz: Double, scale: Double, left: Boolean) =
        Pose(doubleArrayOf(rx, ry, rz), doubleArrayOf(tx, ty, tz), scale, left)

    private val HANDHELD_POSES = linkedMapOf(
        "thirdperson_righthand" to pose(0.0, -90.0, 55.0, 0.0, 4.0, 0.5, 0.85, false),
        "thirdperson_lefthand" to pose(0.0, 90.0, -55.0, 0.0, 4.0, 0.5, 0.85, true),
        "firstperson_righthand" to pose(0.0, -90.0, 25.0, 1.13, 3.2, 1.13, 0.68, false),
        "firstperson_lefthand" to pose(0.0, 90.0, -25.0, 1.13, 3.2, 1.13, 0.68, true),
    )
    private val GENERATED_POSES = linkedMapOf(
        "thirdperson_righthand" to pose(0.0, 0.0, 0.0, 0.0, 3.0, 1.0, 0.55, false),
        "thirdperson_lefthand" to pose(0.0, 0.0, 0.0, 0.0, 3.0, 1.0, 0.55, true),
        "firstperson_righthand" to pose(0.0, -90.0, 25.0, 1.13, 3.2, 1.13, 0.68, false),
        "firstperson_lefthand" to pose(0.0, 90.0, -25.0, 1.13, 3.2, 1.13, 0.68, true),
    )

    /** Where a sword or tool is held: texture pixel (2, 13), in model units from the model's centre. */
    private val GRIP = doubleArrayOf(-5.5, -5.5, 0.0)

    /** The `display` block for the four hand poses, [scale] times vanilla's size. */
    fun display(handheld: Boolean, scale: Double): String =
        (if (handheld) HANDHELD_POSES else GENERATED_POSES).entries.joinToString(",", "{", "}") { (name, pose) ->
            val newScale = pose.scale * scale
            // The client mirrors a left-hand pose (negates its y and z rotation and x translation) before using it.
            val sign = if (pose.leftHand) -1.0 else 1.0
            val rotation = doubleArrayOf(pose.rotation[0], sign * pose.rotation[1], sign * pose.rotation[2])
            val drift = rotate(rotation, DoubleArray(3) { GRIP[it] * (newScale - pose.scale) })
            val t = doubleArrayOf(
                (pose.translation[0] - sign * drift[0]).coerceIn(-80.0, 80.0),
                (pose.translation[1] - drift[1]).coerceIn(-80.0, 80.0),
                (pose.translation[2] - drift[2]).coerceIn(-80.0, 80.0),
            )
            """"$name":{"rotation":[${fmt(pose.rotation)}],"translation":[${fmt(t)}],"scale":[${fmt(doubleArrayOf(newScale, newScale, newScale))}]}"""
        }

    /** Rotates [v] like the client's `rotationXYZ(x, y, z)` (Z first, then Y, then X), angles in degrees. */
    internal fun rotate(degrees: DoubleArray, v: DoubleArray): DoubleArray {
        val (x, y, z) = degrees.map(Math::toRadians)
        var a = doubleArrayOf(v[0] * Math.cos(z) - v[1] * Math.sin(z), v[0] * Math.sin(z) + v[1] * Math.cos(z), v[2])
        a = doubleArrayOf(a[0] * Math.cos(y) + a[2] * Math.sin(y), a[1], -a[0] * Math.sin(y) + a[2] * Math.cos(y))
        return doubleArrayOf(a[0], a[1] * Math.cos(x) - a[2] * Math.sin(x), a[1] * Math.sin(x) + a[2] * Math.cos(x))
    }

    private fun fmt(values: DoubleArray) = values.joinToString(",") { String.format(java.util.Locale.ROOT, "%.3f", it).trimEnd('0').trimEnd('.').ifEmpty { "0" }.let { s -> if (s == "-0") "0" else s } }
}