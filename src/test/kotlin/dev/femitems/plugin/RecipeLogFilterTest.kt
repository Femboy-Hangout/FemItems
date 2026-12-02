package dev.femitems.plugin

import org.apache.logging.log4j.Level
import org.apache.logging.log4j.core.Filter
import org.apache.logging.log4j.core.impl.Log4jLogEvent
import org.apache.logging.log4j.message.ParameterizedMessage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RecipeLogFilterTest {
    private fun event(text: String, vararg params: Any) =
        Log4jLogEvent.newBuilder().setLevel(Level.ERROR).setLoggerName("net.minecraft.stats.ServerRecipeBook")
            .setMessage(ParameterizedMessage(text, *params)).build()

    @Test
    fun `only the unrecognized recipe lines for our own namespace are hidden`() {
        val ours = "Tried to load unrecognized recipe: ResourceKey[minecraft:recipe / femitems:platinum_sword_craft] removed now."
        assertTrue(RecipeLogFilter.matches(ours, "femitems"))
        assertFalse(RecipeLogFilter.matches("Tried to load unrecognized recipe: ResourceKey[minecraft:recipe / otherplugin:thing] removed now.", "femitems"))
        assertFalse(RecipeLogFilter.matches("Loaded 48 recipes from femitems: config", "femitems"))

        val filter = RecipeLogFilter("femitems")
        // Vanilla logs it with a {} parameter; the filter reads the finished text.
        assertEquals(Filter.Result.DENY, filter.filter(event("Tried to load unrecognized recipe: {} removed now.", "ResourceKey[minecraft:recipe / femitems:emberblade]")))
        assertEquals(Filter.Result.NEUTRAL, filter.filter(event("Tried to load unrecognized recipe: {} removed now.", "ResourceKey[minecraft:recipe / minecraft:stick]")))
        assertEquals(Filter.Result.NEUTRAL, filter.filter(event("Something else entirely")))
    }
}
