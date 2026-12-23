package dev.femitems.plugin.jukebox

/**
 * A playable track. Note songs carry [notes] timed in song ticks (`tempo` ticks per second); resource-pack
 * tracks carry a single [soundEvent] played once, with [lengthTicks] in server ticks (tempo 20).
 */
data class Song(
    val id: String,
    val title: String,
    val tempo: Float,
    val lengthTicks: Int,
    val notes: List<Note>,
    val soundEvent: String? = null,
    val discMaterial: String? = null,
    /** The song's group: the first folder under `gnbs/` (lower case), [SongGroups.OTHER] for loose files. */
    val group: String = SongGroups.OTHER,
    /** Credits, from the `.nbs` header (kept in the `.gnbs`) or `credits:` in jukebox/config.yml; "" when unknown. */
    val author: String = "",
    val originalAuthor: String = "",
    val description: String = "",
) {
    val isResourcePackTrack: Boolean get() = !soundEvent.isNullOrBlank()

    /** A remake of someone else's song: it names an original author, or sits in the covers group. */
    val isCover: Boolean get() = originalAuthor.isNotBlank() || group == SongGroups.COVERS
}

/** Credits set by hand in `credits:` of jukebox/config.yml; a null field keeps what the song file says. */
data class CreditOverride(val author: String? = null, val originalAuthor: String? = null, val description: String? = null)

fun Song.withCredits(override: CreditOverride?): Song = if (override == null) this else copy(
    author = override.author ?: author,
    originalAuthor = override.originalAuthor ?: originalAuthor,
    description = override.description ?: description,
)

/**
 * Song groups are folders: `gnbs/originals/`, `gnbs/covers/`, any other folder name, and loose files ("other").
 * Pure helpers; display names come from messages.yml in [JukeboxMenu].
 */
object SongGroups {
    const val ORIGINALS = "originals"
    const val COVERS = "covers"
    const val OTHER = "other"
    /** Resource-pack disc tracks (admin only); not a folder. */
    const val CUSTOM_DISCS = "custom-discs"

    /** The group of a file at [relative] (a path inside `gnbs/` or `convert/`, with `/`). */
    fun ofPath(relative: String): String =
        relative.replace('\\', '/').substringBeforeLast('/', "").substringBefore('/').lowercase(java.util.Locale.ROOT).ifEmpty { OTHER }

    /** Originals, covers, then other folders A-Z, loose files last. */
    val order: Comparator<String> = compareBy<String> {
        when (it) { ORIGINALS -> 0; COVERS -> 1; OTHER -> 3; CUSTOM_DISCS -> 4; else -> 2 }
    }.thenBy { it }

    /** [songs] by group, in [order]; each group's songs keep their order. Empty groups are left out. */
    fun grouped(songs: List<Song>): List<Pair<String, List<Song>>> =
        songs.groupBy(Song::group).toSortedMap(order).map { (group, list) -> group to list }
}

/**
 * One note event. Raw NBS notes use [instrument]/[key]/[velocity]; resolved notes (everything produced by
 * [GnbsReader]) carry an explicit [soundEvent], [volume] and [pitch]. A [stop] note silences [soundEvent].
 */
data class Note(
    val tick: Int,
    val instrument: Int,
    val key: Int,
    val velocity: Int,
    val soundEvent: String? = null,
    val stop: Boolean = false,
    val volume: Float = velocity / 100f,
    val pitch: Float = 0f,
)

/** Vanilla note-block instruments in NBS/GNBS index order. */
internal val NOTE_BLOCK_INSTRUMENTS = listOf(
    "harp", "bass", "basedrum", "snare", "hat", "guitar", "flute", "bell", "chime", "xylophone",
    "iron_xylophone", "cow_bell", "didgeridoo", "bit", "banjo", "pling", "trumpet", "trumpet_exposed",
    "trumpet_weathered", "trumpet_oxidized",
)

internal fun noteBlockSound(index: Int): String? =
    NOTE_BLOCK_INSTRUMENTS.getOrNull(index)?.let { "minecraft:block.note_block.$it" }

/**
 * A jukebox playlist: the songs of the discs stored in a jukebox, played in order or shuffled, looping until
 * stopped. Global-region thread only (it lives in a [MusicService] playback).
 */
class Playlist(songs: List<Song>, val shuffle: Boolean, private val random: java.util.Random = java.util.Random()) {
    @Volatile
    var songs: List<Song> = songs
        private set
    private var position = -1

    /** The first song to play, or null when nothing is stored. */
    fun first(): Song? {
        val list = songs
        if (list.isEmpty()) return null
        position = if (shuffle) random.nextInt(list.size) else 0
        return list[position]
    }

    /** The song after the current one: the next in order (back to the first after the last), or a random other one. */
    fun next(): Song? {
        val list = songs
        if (list.isEmpty()) return null
        position = when {
            !shuffle -> (position + 1).mod(list.size)
            list.size == 1 -> 0
            else -> {
                val current = position.coerceIn(0, list.size - 1)
                random.nextInt(list.size - 1).let { if (it >= current) it + 1 else it }
            }
        }
        return list[position]
    }

    /** Discs were stored or taken out while playing: keep going from [current] in the new list. */
    fun replace(newSongs: List<Song>, current: Song?) {
        songs = newSongs
        val found = current?.let { c -> newSongs.indexOfFirst { it.id == c.id } } ?: -1
        position = if (found >= 0) found else (position - 1).coerceIn(-1, newSongs.size - 1)
    }
}
