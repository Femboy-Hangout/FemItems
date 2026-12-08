package dev.femitems.plugin.items

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import kotlin.math.abs
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** `held-scale` (2.43.0): a weapon drawn bigger in the hands, grip kept in place. */
class HeldScaleTest {
    private fun loader(contents: Path) = ContentPackLoader(contents, enchantmentExists = { true }, attributeExists = { true })

    private fun pack(contents: Path, body: String, material: String = "NETHERITE_SWORD") {
        val folder = contents.resolve("custom")
        Files.createDirectories(folder.resolve("textures/item"))
        Files.writeString(folder.resolve("items.yml"), "items:\n  blade:\n    material: $material\n    texture: item/blade\n$body")
        Files.write(folder.resolve("textures/item/blade.png"), "png".toByteArray())
    }

    @Test
    fun `held-scale is read and checked`(@TempDir root: Path) {
        val ok = root.resolve("ok")
        pack(ok, "    held-scale: 1.3\n")
        assertEquals(1.3, loader(ok).load().single().items.single().heldScale)
        fun error(body: String, material: String = "NETHERITE_SWORD"): String {
            val contents = root.resolve("c-${System.nanoTime()}")
            pack(contents, body, material)
            return assertFailsWith<ContentPackException> { loader(contents).load() }.message!!
        }
        assertContains(error("    held-scale: 3\n"), "held-scale must be 1 to 2")
        assertContains(error("    held-scale: big\n"), "held-scale must be a number")
        assertContains(error("    held-scale: 1.2\n", "BOW"), "held-scale isn't for bows")
    }

    @Test
    fun `the model gets bigger hand poses and keeps its icon`(@TempDir contents: Path) {
        pack(contents, "    held-scale: 1.25\n")
        val model = String(
            ResourcePackBuilder.entries(loader(contents).load()).getValue("assets/custom/models/item/blade.json"),
            StandardCharsets.UTF_8,
        )
        assertContains(model, "\"thirdperson_righthand\":{\"rotation\":[0,-90,55]")
        assertContains(model, "\"scale\":[1.063,1.063,1.063]") // 0.85 x 1.25
        assertContains(model, "firstperson_lefthand")
        assertFalse(model.contains("\"gui\""), "the icon in menus keeps vanilla's size")
    }

    @Test
    fun `without held-scale the model has no display block`(@TempDir contents: Path) {
        pack(contents, "")
        val model = String(
            ResourcePackBuilder.entries(loader(contents).load()).getValue("assets/custom/models/item/blade.json"),
            StandardCharsets.UTF_8,
        )
        assertFalse(model.contains("display"))
    }

    @Test
    fun `at scale 1 the poses are vanilla's and the grip doesn't move`() {
        val display = HeldScale.display(handheld = true, scale = 1.0)
        assertContains(display, "\"thirdperson_righthand\":{\"rotation\":[0,-90,55],\"translation\":[0,4,0.5],\"scale\":[0.85,0.85,0.85]}")
        assertContains(display, "\"firstperson_lefthand\":{\"rotation\":[0,90,-25],\"translation\":[1.13,3.2,1.13],\"scale\":[0.68,0.68,0.68]}")
    }

    @Test
    fun `rotation follows the client's Z then Y then X order`() {
        fun close(expected: DoubleArray, actual: DoubleArray) =
            assertTrue(expected.indices.all { abs(expected[it] - actual[it]) < 1e-9 }, "${expected.toList()} != ${actual.toList()}")
        close(doubleArrayOf(0.0, 1.0, 0.0), HeldScale.rotate(doubleArrayOf(0.0, 0.0, 90.0), doubleArrayOf(1.0, 0.0, 0.0)))
        close(doubleArrayOf(0.0, 0.0, -1.0), HeldScale.rotate(doubleArrayOf(0.0, 90.0, 0.0), doubleArrayOf(1.0, 0.0, 0.0)))
        // Z first: x -> y, then X by 90: y -> z.
        close(doubleArrayOf(0.0, 0.0, 1.0), HeldScale.rotate(doubleArrayOf(90.0, 0.0, 90.0), doubleArrayOf(1.0, 0.0, 0.0)))
    }

}
