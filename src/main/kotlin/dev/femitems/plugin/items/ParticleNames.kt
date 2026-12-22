package dev.femitems.plugin.items

import org.bukkit.Material
import org.bukkit.Particle
import org.bukkit.inventory.ItemStack

/**
 * Particles by name (case doesn't matter). 26.4 removed the ITEM_SNOWBALL particle; the same look is the ITEM particle
 * showing a snowball, so on 26.4 ITEM_SNOWBALL becomes ITEM and [data] hands it the snowball. On 26.3 ITEM_SNOWBALL is
 * used as it is.
 */
object ParticleNames {
    private val FALLBACKS = mapOf("ITEM_SNOWBALL" to "ITEM")

    fun of(name: String): Particle? {
        val upper = name.trim().uppercase().removePrefix("MINECRAFT:")
        runCatching { return Particle.valueOf(upper) }
        return FALLBACKS[upper]?.let { runCatching { Particle.valueOf(it) }.getOrNull() }
    }

    /** The data a particle from [of] needs (the snowball for ITEM); null for particles that take none. */
    fun data(particle: Particle): Any? = if (particle == Particle.ITEM) ItemStack(Material.SNOWBALL) else null

    /** Usable from a content pack: needs no data, or [data] supplies it. */
    fun usable(particle: Particle): Boolean = particle.dataType == Void::class.java || data(particle) != null
}
