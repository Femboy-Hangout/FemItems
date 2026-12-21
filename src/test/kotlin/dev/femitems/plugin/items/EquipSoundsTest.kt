package dev.femitems.plugin.items

import net.kyori.adventure.key.Key
import org.bukkit.NamespacedKey
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** EquipSounds reads the equip sound whether the server gives a Key (Paper 26.3) or a Sound (26.4+, a Keyed). */
class EquipSoundsTest {
    @Test
    fun `a key is taken as it is (26_3)`() {
        val key = NamespacedKey.minecraft("item.armor.equip_netherite")
        assertEquals(key as Key, EquipSounds.keyOf(key))
    }

    @Test
    fun `a sound gives its key (26_4)`() {
        val sound = net.kyori.adventure.key.Keyed { Key.key("custom", "equip.platinum") }
        assertEquals(Key.key("custom", "equip.platinum"), EquipSounds.keyOf(sound))
    }

    @Test
    fun `no sound is null`() {
        assertNull(EquipSounds.keyOf(null))
    }
}
