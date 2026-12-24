package me.angeschossen.lands.api

import me.angeschossen.lands.api.land.Area
import me.angeschossen.lands.api.player.LandPlayer
import org.bukkit.Location
import org.bukkit.plugin.Plugin
import java.util.UUID

/** Test stand-in with the Lands 9.6.0 signatures FemItems looks up by reflection (LandsProtectionTest). */
interface LandsIntegration {
    fun getArea(location: Location): Area?
    fun getLandPlayer(id: UUID): LandPlayer?

    companion object {
        var current: LandsIntegration? = null

        @JvmStatic
        fun of(plugin: Plugin): LandsIntegration = current!!
    }
}
