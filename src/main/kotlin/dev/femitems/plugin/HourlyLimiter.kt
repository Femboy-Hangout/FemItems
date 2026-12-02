package dev.femitems.plugin

import java.util.ArrayDeque
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * "At most N per hour" per player and drop rule (`max-per-hour`). Thread-safe: on Folia, mobs die on many region
 * threads at once. State lives only in memory, so a restart starts every count from zero.
 */
class HourlyLimiter(private val now: () -> Long = System::currentTimeMillis) {
    private val taken = ConcurrentHashMap<String, ArrayDeque<Long>>()

    /** Counts one for [player] and [rule] if fewer than [max] were counted in the last hour; false when at the limit. */
    fun tryTake(player: UUID, rule: String, max: Int): Boolean {
        val times = taken.computeIfAbsent("$player|$rule") { ArrayDeque() }
        synchronized(times) {
            val time = now()
            while (times.isNotEmpty() && times.peekFirst() <= time - HOUR_MILLIS) times.pollFirst()
            if (times.size >= max) return false
            times.addLast(time)
            return true
        }
    }

    private companion object {
        const val HOUR_MILLIS = 60L * 60 * 1000
    }
}
