package dev.femitems.plugin.items

import dev.femitems.api.FemItemsSkins
import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack

/** [FemItemsSkins] for other plugins, registered with Bukkit's ServicesManager. */
class SkinApi(private val items: CustomItemService, private val selections: SkinSelectionService) : FemItemsSkins {
    override fun skinIds(): List<String> = items.skins().map(CustomItemDefinition::id)

    override fun skinPermission(skinId: String): String? = items.skins().firstOrNull { it.id == skinId.lowercase() }?.skinPermission

    override fun canUse(player: Player, skinId: String): Boolean = items.canUseSkin(player, skinId)

    override fun usableSkinIds(player: Player): List<String> = items.skins().filter { player.hasPermission(it.skinPermission) }.map(CustomItemDefinition::id)

    override fun skinIcon(skinId: String): ItemStack? = items.skins().firstOrNull { it.id == skinId.lowercase() }?.let { items.create(it.id) }

    override fun skinMaterial(skinId: String): Material? = items.skins().firstOrNull { it.id == skinId.lowercase() }?.material

    override fun applySkin(player: Player, skinId: String): Boolean {
        val material = skinMaterial(skinId) ?: return false
        val (slot, item) = items.skinTarget(player, material) ?: return false
        if (items.applySkin(item, skinId, player) != CustomItemService.SkinResult.APPLIED) return false
        player.equipment.setItem(slot, item)
        return true
    }

    override fun removeSkin(player: Player): Boolean {
        val (slot, item) = items.skinTarget(player, null) ?: return false
        if (!items.removeSkin(item)) return false
        player.equipment.setItem(slot, item)
        return true
    }

    override fun skinOf(item: ItemStack?): String? = items.skinOf(item)

    override fun selectSkin(player: Player, skinId: String): Boolean =
        selections.select(player, skinId) == SkinSelectionService.SelectResult.SELECTED

    override fun deselectSkin(player: Player, skinId: String?): Boolean = selections.deselect(player, skinId)

    override fun selectedSkins(player: Player): List<String> = selections.selected(player)
}
