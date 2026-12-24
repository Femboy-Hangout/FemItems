package me.angeschossen.lands.api.flags.type

interface RoleFlag

object Flags {
    @JvmField val BLOCK_PLACE: RoleFlag = object : RoleFlag {}
    @JvmField val BLOCK_BREAK: RoleFlag = object : RoleFlag {}
}
