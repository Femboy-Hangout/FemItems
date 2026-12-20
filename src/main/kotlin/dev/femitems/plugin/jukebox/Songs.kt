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
) {
    val isResourcePackTrack: Boolean get() = !soundEvent.isNullOrBlank()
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
