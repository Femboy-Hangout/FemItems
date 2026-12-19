package dev.femitems.plugin.items

import org.junit.jupiter.api.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PackResendTest {
    private fun loaded(pack: String?, settings: ResourcePackSettings = ResourcePackSettings(mode = PackMode.SELF_HOST)) =
        LoadedItems(emptyList(), emptyMap(), emptyMap(), pack?.let { BuiltResourcePack(it.toByteArray()) }, settings)

    @Test
    fun `the pack goes to players online after a plugin reload, a changed pack or changed settings`() {
        // Enabling again (plm reload FemItems): the previous state is EMPTY, so the built pack is sent.
        assertTrue(LoadedItems.packChanged(LoadedItems.EMPTY, loaded("pack")))
        assertTrue(LoadedItems.packChanged(loaded("old"), loaded("new")))
        assertTrue(LoadedItems.packChanged(loaded("pack"), loaded("pack", ResourcePackSettings(mode = PackMode.SELF_HOST, required = true))))
        // /femitems reload with nothing changed: not sent again.
        assertFalse(LoadedItems.packChanged(loaded("pack"), loaded("pack")))
    }
}
