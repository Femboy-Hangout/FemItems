package dev.femitems.plugin.settings

import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack

/**
 * FemItems' page in FemCore's `/settings`. Registered in Bukkit's services; FemCore finds every service whose
 * interface is named `FemSettings` and calls these three by reflection, so neither plugin compiles against the
 * other. Keep the names and parameter types exactly like this (FemCore's `settings/PluginSettings`).
 * Every method runs on the player's own thread.
 */
interface FemSettings {
    /** The button on /settings' first page, or null to hide the page from this player. */
    fun category(player: Player): ItemStack?

    /** The buttons by id, in order. */
    fun settings(player: Player): Map<String, ItemStack>

    /** A click on a button. Returns true to have FemCore draw the page again. */
    fun click(player: Player, id: String, right: Boolean): Boolean
}
