package dev.femitems.plugin

import java.util.ArrayDeque
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * "At most N per hour" per player and drop rule (`max-per-hour`). Thread-safe: on Folia, mobs die on many region
 * threads at once; each key is only ever changed inside [ConcurrentHashMap.compute], which is atomic per key.
 * State lives only in memory, so a restart starts every count from zero. An entry with nothing left in the last hour
 * is dropped (by [tryTake] itself or by [prune]), so the map only holds players who recently got drops.
 */
class HourlyLimiter(private val now: () -> Long = System::currentTimeMillis) {
    private val taken = ConcurrentHashMap<String, ArrayDeque<Long>>()

    /** Counts one for [player] and [rule] if fewer than [max] were counted in the last hour; false when at the limit. */
    fun tryTake(player: UUID, rule: String, max: Int): Boolean {
        var allowed = false
        taken.compute("$player|$rule") { _, existing ->
            val times = existing ?: ArrayDeque()
            val time = now()
            expire(times, time)
            if (times.size < max) {
                times.addLast(time)
                allowed = true
            }
            times.takeIf { it.isNotEmpty() }
        }
        return allowed
    }

    /** Forgets entries with no drops in the last hour (run every few minutes). */
    fun prune() {
        val time = now()
        for (key in taken.keys) {
            taken.computeIfPresent(key) { _, times -> expire(times, time); times.takeIf { it.isNotEmpty() } }
        }
    }

    /** Player and rule pairs being tracked (for `/femitems stats`). */
    fun size(): Int = taken.size

    private fun expire(times: ArrayDeque<Long>, time: Long) {
        while (times.isNotEmpty() && times.peekFirst() <= time - HOUR_MILLIS) times.pollFirst()
    }

    companion object {
        const val HOUR_MILLIS = 60L * 60 * 1000
    }
}
