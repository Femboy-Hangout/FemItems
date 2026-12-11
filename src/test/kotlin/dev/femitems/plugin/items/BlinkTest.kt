package dev.femitems.plugin.items

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Blink where you look (2.44.0): landing on top of the aimed-at block. */
class BlinkTest {
    @Test
    fun `landing stays on the block where the ray hit it`() {
        // Hit the middle of the top face: stand right there.
        assertEquals(10.5 to -3.5, Abilities.landingXZ(10.5, -3.5, 10, -4))
        // Hit the north side face at its edge (z = 8.0): step in so the feet are on the block.
        assertEquals(0.5 to 8.3, Abilities.landingXZ(0.5, 8.0, 0, 8))
        assertEquals(0.7 to 8.7, Abilities.landingXZ(0.99, 8.99, 0, 8))
    }

    @Test
    fun `a blink climbs at most three blocks`() {
        assertTrue(Abilities.climbAllowed(-60.0, -58.0)) // a 2-block ledge
        assertTrue(Abilities.climbAllowed(-60.0, -57.0))
        assertFalse(Abilities.climbAllowed(-60.0, -56.5))
        assertTrue(Abilities.climbAllowed(-60.0, -70.0)) // down is fine
    }
}
