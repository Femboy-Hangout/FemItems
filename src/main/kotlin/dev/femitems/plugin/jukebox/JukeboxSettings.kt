package dev.femitems.plugin.jukebox

import net.kyori.adventure.bossbar.BossBar
import org.bukkit.configuration.ConfigurationSection
import java.util.Locale

/** Immutable snapshot of `jukebox/config.yml`. */
data class JukeboxSettings(
    val bossBar: Boolean = true,
    val bossBarColor: BossBar.Color = BossBar.Color.PURPLE,
    val radius: Double = 32.0,
    val defaultVolume: Float = 1f,
    val tickInterval: Long = 1,
    /** The content-pack item that is the craftable Custom Jukebox (`player-jukebox.item`). */
    val playerJukeboxItem: String = DEFAULT_PLAYER_ITEM,
    /** Song ids (file names without `.nbs`/`.gnbs`) a Custom Jukebox can play (`player-jukebox.songs`). */
    val playerSongs: Set<String> = emptySet(),
    /** Song groups (folder names) a Custom Jukebox plays in full (`player-jukebox.groups`), lower case. */
    val playerGroups: Set<String> = setOf(SongGroups.ORIGINALS),
    /** `credits:` overrides by song id. */
    val credits: Map<String, CreditOverride> = emptyMap(),
    /** Song groups players have to unlock (`library.earnable-groups`), lower case; other songs are free. */
    val earnableGroups: Set<String> = setOf(SongGroups.COVERS),
    /** The content-pack item that is a Mystery Disc (`mystery-disc.item`). */
    val mysteryDiscItem: String = DEFAULT_MYSTERY_DISC,
    /** Hours between two Mystery Disc redemptions per player (`mystery-disc.cooldown-hours`; 0 = none). */
    val mysteryDiscCooldownHours: Double = 24.0,
    /** Disc storage and playlists on vanilla jukeboxes and the Admin Jukebox (`disc-storage.enabled`); off by default. */
    val discStorage: Boolean = false,
) {
    val mysteryDiscCooldownMillis: Long get() = (mysteryDiscCooldownHours * 3_600_000).toLong()

    /** Whether a Custom Jukebox may play [song]: its group is in [playerGroups] or its id in [playerSongs] (any case). */
    fun playerMayPlay(song: Song): Boolean =
        !song.isResourcePackTrack && (song.group in playerGroups || playerSongs.any { it.equals(song.id, ignoreCase = true) })

    companion object {
        fun from(config: ConfigurationSection): JukeboxSettings {
            val colorName = config.getString("jukebox.bossbar-color", "PURPLE").orEmpty().trim()
            val color = BossBar.Color.NAMES.value(colorName.lowercase(Locale.ROOT)) ?: BossBar.Color.PURPLE
            return JukeboxSettings(
                bossBar = config.getBoolean("jukebox.bossbar", true),
                bossBarColor = color,
                radius = config.getDouble("jukebox.radius", 32.0).coerceAtLeast(0.0),
                defaultVolume = config.getDouble("playback.default-volume", 1.0).toFloat().coerceIn(0f, 2f),
                tickInterval = config.getLong("playback.tick-interval", 1).coerceIn(1, 20),
                playerJukeboxItem = config.getString("player-jukebox.item", DEFAULT_PLAYER_ITEM).orEmpty().trim().lowercase(Locale.ROOT)
                    .ifEmpty { DEFAULT_PLAYER_ITEM },
                playerSongs = config.getStringList("player-jukebox.songs").map(String::trim).filter(String::isNotEmpty).toSet(),
                discStorage = config.getBoolean("disc-storage.enabled", false),
                playerGroups = if (config.isList("player-jukebox.groups")) {
                    config.getStringList("player-jukebox.groups").map { it.trim().lowercase(Locale.ROOT) }.filter(String::isNotEmpty).toSet()
                } else {
                    setOf(SongGroups.ORIGINALS)
                },
                credits = config.getConfigurationSection("credits")?.let { section ->
                    section.getKeys(false).mapNotNull { id ->
                        val entry = section.getConfigurationSection(id) ?: return@mapNotNull null
                        id to CreditOverride(
                            author = entry.getString("author")?.trim(),
                            originalAuthor = entry.getString("original-author")?.trim(),
                            description = entry.getString("description")?.trim(),
                        )
                    }.toMap()
                }.orEmpty(),
                earnableGroups = if (config.isList("library.earnable-groups")) {
                    config.getStringList("library.earnable-groups").map { it.trim().lowercase(Locale.ROOT) }.filter(String::isNotEmpty).toSet()
                } else {
                    setOf(SongGroups.COVERS)
                },
                mysteryDiscItem = config.getString("mystery-disc.item", DEFAULT_MYSTERY_DISC).orEmpty().trim().lowercase(Locale.ROOT)
                    .ifEmpty { DEFAULT_MYSTERY_DISC },
                mysteryDiscCooldownHours = config.getDouble("mystery-disc.cooldown-hours", 24.0).coerceAtLeast(0.0),
            )
        }

        const val DEFAULT_PLAYER_ITEM = "custom:custom_jukebox"
        const val DEFAULT_MYSTERY_DISC = "custom:mystery_disc"
    }
}

/**
 * Pure song clock: advances one playback position by [serverTicks] server ticks and returns the notes that
 * became due. Kept free of server calls so it can be unit-tested.
 */
class SongClock(val song: Song) {
    var position = 0.0
        private set
    var noteIndex = 0
        private set

    val tick: Int get() = position.toInt()
    val finished: Boolean get() = tick >= song.lengthTicks

    /** Remaining-progress fraction for the bossbar (1 = just started, 0 = finished). */
    val remaining: Float
        get() = if (song.lengthTicks <= 0) 0f else (1f - tick / song.lengthTicks.toFloat()).coerceIn(0f, 1f)

    fun advance(serverTicks: Long): List<Note> {
        position += song.tempo / 20.0 * serverTicks
        val now = tick
        if (noteIndex >= song.notes.size || song.notes[noteIndex].tick > now) return emptyList()
        val due = ArrayList<Note>()
        while (noteIndex < song.notes.size && song.notes[noteIndex].tick <= now) due += song.notes[noteIndex++]
        return due
    }

    fun reset() {
        position = 0.0
        noteIndex = 0
    }
}

/** Resolves NBS/GNBS custom-sample paths to sound-event IDs using `gnbs-sounds.yml` mappings. */
class SoundResolver(mappings: Map<String, String>) {
    private val mappings: Map<String, String> = mappings.mapKeys { normalize(it.key) }

    fun resolve(sample: String?): String? {
        if (sample.isNullOrBlank()) return null
        val normalized = normalize(sample)
        val mapped = mappings[normalized] ?: mappings[normalized.removeSuffix(".ogg")]
        if (mapped != null) return mapped
        if (':' in sample && '\\' !in sample && '/' !in sample) return sample
        var path = normalized.removeSuffix(".ogg").removePrefix("custom/").removePrefix("minecraft/")
        if (path.startsWith("note/")) path = "block.note_block." + path.substring(5)
        if (path.startsWith("note.")) path = "block.note_block." + path.substring(5)
        if (path.startsWith("block/") || path.startsWith("entity/") || path.startsWith("item/")) path = path.replace('/', '.')
        return if (VALID_PATH.matches(path)) "minecraft:$path" else null
    }

    companion object {
        private val VALID_PATH = Regex("[a-z0-9_./-]+")
        fun normalize(value: String): String =
            value.trim().replace('\\', '/').replace(Regex("(?i)^minecraft:"), "").lowercase(Locale.ROOT)

        /** Linear volume step used by the GUI volume buttons; rounds to one decimal. */
        fun stepVolume(current: Float, delta: Float): Float =
            (((current + delta).coerceIn(0f, 2f)) * 10f).let { kotlin.math.round(it) / 10f }
    }
}
