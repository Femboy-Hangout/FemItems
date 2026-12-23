package dev.femitems.plugin.jukebox

import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.persistence.PersistentDataType
import java.util.Locale

/**
 * Each player's song library: the songs of the earnable groups (`library.earnable-groups`, covers by default) they
 * have unlocked, from Mystery Discs or `/femjukebox unlock`. Songs of other groups are free for everyone, and
 * `femjukebox.admin` holders have every song.
 *
 * Saved on the player (persistent data), so every read and write must run on the player's own thread.
 */
object SongLibrary {
    private val LIBRARY = checkNotNull(NamespacedKey.fromString("femjukebox:library"))
    private val LAST_REDEEM = checkNotNull(NamespacedKey.fromString("femjukebox:last_redeem"))

    /** Unlocked song ids, lower case. */
    fun owned(player: Player): Set<String> =
        player.persistentDataContainer.get(LIBRARY, PersistentDataType.STRING)
            ?.split('\n')?.filter(String::isNotEmpty)?.toSet().orEmpty()

    private fun save(player: Player, ids: Set<String>) {
        if (ids.isEmpty()) player.persistentDataContainer.remove(LIBRARY)
        else player.persistentDataContainer.set(LIBRARY, PersistentDataType.STRING, ids.sorted().joinToString("\n"))
    }

    /** Adds [songId]; false when it was already unlocked. */
    fun unlock(player: Player, songId: String): Boolean {
        val owned = owned(player)
        val id = songId.lowercase(Locale.ROOT)
        if (id in owned) return false
        save(player, owned + id)
        return true
    }

    /** Takes [songId] away; false when it wasn't unlocked. */
    fun lock(player: Player, songId: String): Boolean {
        val owned = owned(player)
        val id = songId.lowercase(Locale.ROOT)
        if (id !in owned) return false
        save(player, owned - id)
        return true
    }

    /** Whether [player] may hear [song] from their own choice (personal music, or picking it at a Custom Jukebox). */
    fun has(player: Player, song: Song, settings: JukeboxSettings): Boolean =
        isFree(song, settings) || player.hasPermission(JukeboxFeature.ADMIN_PERMISSION) ||
            song.id.lowercase(Locale.ROOT) in owned(player)

    /** Songs outside the earnable groups need no unlock. */
    fun isFree(song: Song, settings: JukeboxSettings): Boolean = song.group !in settings.earnableGroups

    /** When [player] last redeemed a Mystery Disc (epoch millis), or null. */
    fun lastRedeem(player: Player): Long? = player.persistentDataContainer.get(LAST_REDEEM, PersistentDataType.LONG)

    fun markRedeemed(player: Player, at: Long) =
        player.persistentDataContainer.set(LAST_REDEEM, PersistentDataType.LONG, at)

    /** Milliseconds until [player] may redeem again (0 = now), for a cooldown of [cooldownMillis]. */
    fun cooldownLeft(last: Long?, now: Long, cooldownMillis: Long): Long =
        if (last == null || cooldownMillis <= 0) 0 else (last + cooldownMillis - now).coerceAtLeast(0)

    /** The earnable songs of [catalog] that aren't in [owned]: what a Mystery Disc can give. */
    fun redeemable(catalog: SongCatalog, owned: Set<String>, settings: JukeboxSettings): List<Song> =
        catalog.noteSongs.filter { !isFree(it, settings) && it.id.lowercase(Locale.ROOT) !in owned }
}
