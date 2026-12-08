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
 * Selected skins ([selectSkin]) work the other way round: the player picks a skin once and it shows on whatever
 * matching item they wear (an elytra skin on any elytra in the chest slot) until [deselectSkin]. The choice is saved
 * on the player, and the item itself stays free (the skin comes off when it leaves the slot). This is what a
 * cosmetics menu usually wants.
 *
 * Folia: [applySkin], [removeSkin], [selectSkin] and [deselectSkin] change the player's inventory, so call them on the player's own thread
 * (`player.getScheduler().run(...)`). The other methods can be called from any thread.
 */
interface FemItemsSkins {
    /** Every skin id, in items.yml order. */
    fun skinIds(): List<String>

    /**
     * The permission that unlocks [skinId]: `femitems.skins.<namespace>.<key>`, or the skin's own `permission:` from
     * items.yml. Grant it to give a player the skin (ops have every skin). Null if the skin doesn't exist.
     */
    fun skinPermission(skinId: String): String?

    /** Whether [player] has the permission for [skinId]. */
    fun canUse(player: Player, skinId: String): Boolean

    /** The skins [player] has the permission for, in items.yml order (e.g. what a cosmetics menu shows as owned). */
    fun usableSkinIds(player: Player): List<String>

    /** A copy of the skin's own item (its name, lore and look), e.g. as a menu icon; null if it doesn't exist. */
    fun skinIcon(skinId: String): ItemStack?

    /** The material a skin fits (e.g. [Material.ELYTRA]); null if it doesn't exist. */
    fun skinMaterial(skinId: String): Material?

    /**
     * Puts [skinId] on the item [player] is wearing in the chest slot, else holding in the main or off hand, that
     * matches the skin's material. Replaces a skin already on it. @return false if the skin doesn't exist, the
     * player lacks its permission ([skinPermission]) or has no such item there. A skin whose permission is taken
     * away comes off the next time the player joins.
     */
    fun applySkin(player: Player, skinId: String): Boolean

    /** Takes the skin off the first worn or held item that has one. @return false if none has a skin. */
    fun removeSkin(player: Player): Boolean

    /** The skin id on [item], or null. */
    fun skinOf(item: ItemStack?): String?

    /**
     * Selects [skinId] for [player]: from now on it shows on whatever matching item they wear (an elytra skin on any
     * elytra in the chest slot; other skins on the item in hand), saved on the player, until [deselectSkin]. Replaces
     * their selected skin for the same item type. @return false if the skin doesn't exist or the player lacks its
     * permission. If the permission is taken away later, the skin stops showing (and comes back if it is given again).
     */
    fun selectSkin(player: Player, skinId: String): Boolean

    /** Deselects [skinId] (or every selected skin when null) and takes it off. @return false if it wasn't selected. */
    fun deselectSkin(player: Player, skinId: String?): Boolean

    /** The skins [player] has selected, e.g. to mark them as equipped in a menu. */
    fun selectedSkins(player: Player): List<String>
}
