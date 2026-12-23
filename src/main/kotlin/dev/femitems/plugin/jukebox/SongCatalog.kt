package dev.femitems.plugin.jukebox

import org.bukkit.Material
import org.bukkit.configuration.file.YamlConfiguration
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import java.util.TreeMap
import java.util.logging.Logger
import kotlin.math.ceil

/** Immutable song catalog snapshot. Lookups are case-insensitive. */
class SongCatalog(songs: Map<String, Song>) {
    private val byId: Map<String, Song> =
        TreeMap<String, Song>(String.CASE_INSENSITIVE_ORDER).apply { putAll(songs) }

    val size: Int get() = byId.size
    val ids: List<String> get() = byId.keys.toList()
    val all: List<Song> get() = byId.values.toList()
    val noteSongs: List<Song> get() = byId.values.filterNot(Song::isResourcePackTrack)
    val customDiscSongs: List<Song> get() = byId.values.filter(Song::isResourcePackTrack)

    fun song(id: String?): Song? = id?.let(byId::get)

    fun resourcePackTrackForMaterial(material: String): Song? =
        byId.values.firstOrNull { it.isResourcePackTrack && it.discMaterial == material }

    companion object {
        val EMPTY = SongCatalog(emptyMap())
    }
}

/**
 * Loads the catalog from the jukebox data folder:
 * - `.nbs` files in `convert/` are converted to `.gnbs` files in `gnbs/` (sources are kept),
 * - `.gnbs` files in `gnbs/` are loaded as note songs,
 * - `resource-pack-discs.yml` tracks are loaded as resource-pack sound-event songs (`pack-<id>`),
 * - `gnbs-sounds.yml` maps custom sample paths to sound events.
 *
 * Pure file I/O; safe to run on the AsyncScheduler.
 */
class SongCatalogLoader(
    private val folder: Path,
    private val logger: Logger,
    private val materialName: (String) -> String? = { name -> Material.matchMaterial(name)?.name },
) {
    val gnbsFolder: Path get() = folder.resolve("gnbs")
    val convertFolder: Path get() = folder.resolve("convert")
    private val soundsFile: Path get() = folder.resolve("gnbs-sounds.yml")
    private val packDiscsFile: Path get() = folder.resolve("resource-pack-discs.yml")

    fun ensureFolders() {
        Files.createDirectories(gnbsFolder)
        Files.createDirectories(convertFolder)
        if (!Files.exists(soundsFile)) {
            Files.writeString(soundsFile, DEFAULT_SOUND_MAPPINGS, StandardCharsets.UTF_8)
        }
    }

    /**
     * [credits]: `credits:` of jukebox/config.yml by song id (any case). A song's group is the first folder it sits
     * in under `gnbs/` (see [SongGroups]); the same file name in two folders loads once, the first by path.
     */
    fun load(credits: Map<String, CreditOverride> = emptyMap()): SongCatalog {
        ensureFolders()
        val resolver = SoundResolver(loadSoundMappings())
        convertNbsFolder(resolver)
        val overrides = TreeMap<String, CreditOverride>(String.CASE_INSENSITIVE_ORDER).apply { putAll(credits) }
        val songs = TreeMap<String, Song>(String.CASE_INSENSITIVE_ORDER)
        for (path in listFiles(gnbsFolder, ".gnbs")) {
            val relative = gnbsFolder.relativize(path).toString().replace('\\', '/')
            try {
                val read = GnbsReader.read(path, resolver::resolve)
                if (read.id in songs) {
                    logger.warning("Skipping gnbs/$relative: a song called '${read.id}' is already loaded from another folder.")
                    continue
                }
                songs[read.id] = read.copy(group = SongGroups.ofPath(relative)).withCredits(overrides[read.id])
            } catch (e: Exception) {
                logger.warning("Skipping gnbs/$relative: ${e.message}")
            }
        }
        for ((id, track) in loadResourcePackTracks()) songs[id] = track.withCredits(overrides[id])
        return SongCatalog(songs)
    }

    private fun loadSoundMappings(): Map<String, String> {
        if (!Files.exists(soundsFile)) return emptyMap()
        val yaml = YamlConfiguration.loadConfiguration(soundsFile.toFile())
        val section = yaml.getConfigurationSection("sounds") ?: return emptyMap()
        return section.getKeys(false)
            .mapNotNull { key -> section.getString(key)?.trim()?.takeIf(String::isNotBlank)?.let { key to it } }
            .toMap()
    }

    /**
     * `convert/<folders>/x.nbs` becomes `gnbs/<folders>/x.gnbs`, unless an `x.gnbs` already sits in another folder of
     * `gnbs/`: then that one is updated, so sorting only the `.gnbs` files into group folders is enough.
     */
    private fun convertNbsFolder(resolver: SoundResolver) {
        val existing = HashMap<String, Path>()
        for (path in listFiles(gnbsFolder, ".gnbs")) existing.putIfAbsent(path.fileName.toString().lowercase(Locale.ROOT), path)
        for (path in listFiles(convertFolder, ".nbs")) {
            val filename = path.fileName.toString()
            val gnbsName = filename.replace(Regex("(?i)\\.nbs$"), ".gnbs")
            val output = existing[gnbsName.lowercase(Locale.ROOT)]
                ?: gnbsFolder.resolve(convertFolder.relativize(path).resolveSibling(gnbsName).toString())
            try {
                if (NbsToGnbsConverter.convert(path, output, resolver::resolve)) {
                    logger.info("Converted $filename to ${output.fileName}.")
                }
            } catch (e: Exception) {
                logger.warning("Could not convert $filename: ${e.message}")
            }
        }
    }

    private fun loadResourcePackTracks(): Map<String, Song> {
        if (!Files.exists(packDiscsFile)) return emptyMap()
        val yaml = YamlConfiguration.loadConfiguration(packDiscsFile.toFile())
        val tracks = yaml.getConfigurationSection("tracks") ?: return emptyMap()
        val result = LinkedHashMap<String, Song>()
        for (id in tracks.getKeys(false)) {
            val section = tracks.getConfigurationSection(id) ?: continue
            val soundEvent = section.getString("sound-event").orEmpty().trim()
            val duration = section.getDouble("duration-seconds", 0.0)
            val material = materialName(section.getString("material", "MUSIC_DISC_13").orEmpty())
            if (soundEvent.isBlank() || duration <= 0 || material == null) {
                logger.warning("Skipping invalid resource-pack track mapping: $id")
                continue
            }
            val trackId = "pack-$id"
            result[trackId] = Song(
                id = trackId,
                title = section.getString("title")?.takeIf(String::isNotBlank) ?: id,
                tempo = 20f,
                lengthTicks = ceil(duration * 20).toInt(),
                notes = emptyList(),
                soundEvent = soundEvent,
                discMaterial = material,
                group = SongGroups.CUSTOM_DISCS,
            )
        }
        return result
    }

    /** Files ending in [extension] in [dir] and its folders, sorted by their path inside [dir] (any case). */
    private fun listFiles(dir: Path, extension: String): List<Path> {
        if (!Files.isDirectory(dir)) return emptyList()
        return try {
            Files.walk(dir).use { paths ->
                paths.filter { Files.isRegularFile(it) && it.fileName.toString().lowercase(Locale.ROOT).endsWith(extension) }
                    .sorted(compareBy(String.CASE_INSENSITIVE_ORDER) { dir.relativize(it).toString().replace('\\', '/') })
                    .toList()
            }
        } catch (e: IOException) {
            logger.severe("Could not read ${dir.fileName} directory: ${e.message}")
            emptyList()
        }
    }

    companion object {
        private val DEFAULT_SOUND_MAPPINGS = """
            # Map GNBS/NBS custom sample filenames to sound events registered by your resource pack.
            # Use the sample path without .ogg as the key.
            sounds:
              note/harp: minecraft:block.note_block.harp
        """.trimIndent() + "\n"
    }
}
