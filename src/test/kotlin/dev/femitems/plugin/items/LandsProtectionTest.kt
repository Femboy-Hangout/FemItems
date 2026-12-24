package dev.femitems.plugin.items

import me.angeschossen.lands.api.LandsIntegration
import me.angeschossen.lands.api.flags.type.Flags
import me.angeschossen.lands.api.flags.type.RoleFlag
import me.angeschossen.lands.api.land.Area
import me.angeschossen.lands.api.player.LandPlayer
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import java.lang.reflect.Proxy
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Placeable items in Lands claims, against stand-ins with Lands 9.6.0's method signatures. */
class LandsProtectionTest {
    private val owner = UUID(0, 1)
    private val visitor = UUID(0, 2)
    private val spot = Location(null, 0.0, 64.0, 0.0)

    /** A claim where the owner may do everything and others may only place. */
    private val claim = object : Area {
        override fun hasRoleFlag(id: UUID, flag: RoleFlag) = id == owner || flag === Flags.BLOCK_PLACE
        override fun hasRoleFlag(player: LandPlayer, flag: RoleFlag, material: Material?, sendMessage: Boolean) =
            hasRoleFlag((player as Loaded).id, flag)
    }

    private class Loaded(val id: UUID) : LandPlayer

    private fun protection(area: Area?, loaded: Boolean = true): LandsProtection {
        LandsIntegration.current = object : LandsIntegration {
            override fun getArea(location: Location) = area
            override fun getLandPlayer(id: UUID) = if (loaded) Loaded(id) else null
        }
        return LandsProtection.connect(fake<Plugin>())
    }

    private inline fun <reified T> fake(id: UUID? = null): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
            if (method.name == "getUniqueId") id else error("unexpected ${method.name}")
        } as T

    @Test
    fun `a claim decides who places and takes`() {
        val lands = protection(claim)
        assertTrue(lands.canPlace(fake<Player>(owner), spot))
        assertTrue(lands.canBreak(fake<Player>(owner), spot))
        assertTrue(lands.canPlace(fake<Player>(visitor), spot))
        assertFalse(lands.canBreak(fake<Player>(visitor), spot))
    }

    @Test
    fun `a player Lands has not loaded is still checked`() {
        val lands = protection(claim, loaded = false)
        assertTrue(lands.canBreak(fake<Player>(owner), spot))
        assertFalse(lands.canBreak(fake<Player>(visitor), spot))
    }

    @Test
    fun `wilderness is open to everyone`() {
        assertTrue(protection(null).canBreak(fake<Player>(visitor), spot))
    }
}
