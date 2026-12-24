package me.angeschossen.lands.api.land

import me.angeschossen.lands.api.flags.type.RoleFlag
import me.angeschossen.lands.api.player.LandPlayer
import org.bukkit.Material
import java.util.UUID

interface Area {
    fun hasRoleFlag(id: UUID, flag: RoleFlag): Boolean
    fun hasRoleFlag(player: LandPlayer, flag: RoleFlag, material: Material?, sendMessage: Boolean): Boolean
}
