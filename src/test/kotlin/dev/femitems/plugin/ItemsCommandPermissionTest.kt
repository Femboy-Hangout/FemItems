package dev.femitems.plugin

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ItemsCommandPermissionTest {
    @Test
    fun `items is allowed unless the permission is explicitly denied`() {
        // Not set at all (e.g. after a PlugMan reload, where plugin.yml defaults are never registered): allowed.
        assertTrue(FemItemsPlugin.allowedUnlessDenied(isSet = false, has = false))
        assertTrue(FemItemsPlugin.allowedUnlessDenied(isSet = true, has = true))
        // A permission plugin set it to false: denied.
        assertFalse(FemItemsPlugin.allowedUnlessDenied(isSet = true, has = false))
    }
}
