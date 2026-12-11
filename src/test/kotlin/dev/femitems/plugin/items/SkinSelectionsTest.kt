package dev.femitems.plugin.items

import org.bukkit.Material
import org.bukkit.inventory.EquipmentSlot
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

/** Selected skins (2.42.0): what is saved on the player and where a skin shows. */
class SkinSelectionsTest {
    private val materials = mapOf(
        "custom:heart_wings" to Material.ELYTRA,
        "custom:star_wings" to Material.ELYTRA,
        "custom:ruby_blade" to Material.DIAMOND_SWORD,
    )

    @Test
    fun `saved list round trips and ignores blanks and repeats`() {
        assertEquals(emptyList(), SkinSelections.parse(null))
        assertEquals(listOf("custom:heart_wings", "custom:ruby_blade"), SkinSelections.parse(" custom:heart_wings,,custom:ruby_blade,custom:heart_wings"))
        assertEquals("a:b,c:d", SkinSelections.format(listOf("a:b", "c:d")))
    }

    @Test
    fun `selecting replaces the skin for the same item type only`() {
        val start = listOf("custom:heart_wings", "custom:ruby_blade")
        val after = SkinSelections.select(start, "custom:star_wings", Material.ELYTRA, materials::get)
        assertEquals(listOf("custom:ruby_blade", "custom:star_wings"), after)
        assertEquals(after, SkinSelections.select(after, "custom:star_wings", Material.ELYTRA, materials::get))
    }

    @Test
    fun `wearables show in their slot, everything else in the hands`() {
        assertEquals(setOf(EquipmentSlot.CHEST), SkinSelections.showSlots(EquipmentSlot.CHEST))
        assertEquals(setOf(EquipmentSlot.HEAD), SkinSelections.showSlots(EquipmentSlot.HEAD))
        assertEquals(setOf(EquipmentSlot.HAND, EquipmentSlot.OFF_HAND), SkinSelections.showSlots(null))
        assertEquals(setOf(EquipmentSlot.HAND, EquipmentSlot.OFF_HAND), SkinSelections.showSlots(EquipmentSlot.OFF_HAND))
    }
}
