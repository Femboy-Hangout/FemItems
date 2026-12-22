package dev.femitems.plugin.items

import org.bukkit.Particle

/**
 * Particles by name (case doesn't matter). Names a newer Minecraft removed fall back to the closest one it still has,
 * so a content pack written for 26.3 keeps loading on 26.4 (26.4 dropped ITEM_SNOWBALL).
 */
object ParticleNames {
    private val FALLBACKS = mapOf("ITEM_SNOWBALL" to "SNOWFLAKE")

    fun of(name: String): Particle? {
        val upper = name.trim().uppercase().removePrefix("MINECRAFT:")
        runCatching { return Particle.valueOf(upper) }
        return FALLBACKS[upper]?.let { runCatching { Particle.valueOf(it) }.getOrNull() }
    }
}
