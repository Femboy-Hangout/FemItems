package dev.femitems.api

import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack

/**
 * Skins made in FemItems (`skin: true` items in a content pack's items.yml), for other plugins such as a
 * cosmetics menu. Get it with `Bukkit.getServicesManager().load(FemItemsSkins::class.java)` (Java:
 * `Bukkit.getServicesManager().load(FemItemsSkins.class)`); it is null while FemItems isn't enabled.
 *
 * A skin goes onto the player's own item of the same material (an elytra skin onto their elytra), keeping its
 * enchantments, durability and name. While it wears the skin the item is bound to that player: it can't be
 * dropped, stored or handed over, and the skin comes off if they die with it. Skins are ids like `custom:star_wings`.
 *
 * Folia: [applySkin] and [removeSkin] change the player's inventory, so call them on the player's own thread
 * (`player.getScheduler().run(...)`). The other methods can be called from any thread.
 */
interface FemItemsSkins {
    /** Every skin id, in items.yml order. */
    fun skinIds(): List<String>

    /** A copy of the skin's own item (its name, lore and look), e.g. as a menu icon; null if it doesn't exist. */
    fun skinIcon(skinId: String): ItemStack?

    /** The material a skin fits (e.g. [Material.ELYTRA]); null if it doesn't exist. */
    fun skinMaterial(skinId: String): Material?

    /**
     * Puts [skinId] on the item [player] is wearing in the chest slot, else holding in the main or off hand, that
     * matches the skin's material. Replaces a skin already on it. @return false if the skin doesn't exist or the
     * player has no such item there.
     */
    fun applySkin(player: Player, skinId: String): Boolean

    /** Takes the skin off the first worn or held item that has one. @return false if none has a skin. */
    fun removeSkin(player: Player): Boolean

    /** The skin id on [item], or null. */
    fun skinOf(item: ItemStack?): String?
}
