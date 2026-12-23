package dev.femitems.plugin.bedrock

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import java.net.URLClassLoader
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BedrockFormsTest {

    @AfterEach
    fun resetEnabled() {
        BedrockForms.setEnabled(true)
    }

    @Test
    fun `BedrockForms signatures leak no Geyser, Floodgate, Cumulus, or ViaVersion types`() {
        for (method in BedrockForms::class.java.declaredMethods) {
            assertFalse(
                method.returnType.name.startsWith("org.geysermc.") || method.returnType.name.startsWith("com.viaversion."),
                "Unexpected optional API return type on ${method.name}: ${method.returnType.name}",
            )
            for (param in method.parameterTypes) {
                assertFalse(
                    param.name.startsWith("org.geysermc.") || param.name.startsWith("com.viaversion."),
                    "Unexpected optional API parameter type on ${method.name}: ${param.name}",
                )
            }
        }
    }

    @Test
    fun `resolveBackend handles Floodgate-only, standalone Geyser-Spigot, fallback, and error isolation`() {
        val player = UUID.randomUUID()

        // Neither bridge installed: never touches either lookup.
        val floodgateTouched = AtomicBoolean(false)
        val geyserTouched = AtomicBoolean(false)
        assertNull(
            BedrockForms.resolveBackend(
                player,
                false,
                false,
                { floodgateTouched.set(true); true },
                { geyserTouched.set(true); true },
            ),
        )
        assertFalse(floodgateTouched.get())
        assertFalse(geyserTouched.get())

        // Floodgate only: recognizes Bedrock without touching Geyser.
        assertEquals(
            BedrockForms.Backend.FLOODGATE,
            BedrockForms.resolveBackend(
                player,
                true,
                false,
                { true },
                { geyserTouched.set(true); true },
            ),
        )
        assertFalse(geyserTouched.get(), "Geyser must never be probed when Geyser-Spigot is absent")

        // Standalone Geyser-Spigot (no Floodgate): recognizes Bedrock without touching Floodgate.
        assertEquals(
            BedrockForms.Backend.GEYSER,
            BedrockForms.resolveBackend(
                player,
                false,
                true,
                { floodgateTouched.set(true); true },
                { true },
            ),
        )
        assertFalse(floodgateTouched.get(), "Floodgate must never be probed when floodgate is absent")

        // Both installed: Floodgate wins and short-circuits before Geyser.
        assertEquals(
            BedrockForms.Backend.FLOODGATE,
            BedrockForms.resolveBackend(
                player,
                true,
                true,
                { true },
                { geyserTouched.set(true); true },
            ),
        )
        assertFalse(geyserTouched.get())

        // Both installed: Floodgate says false -> falls back to standalone Geyser.
        assertEquals(
            BedrockForms.Backend.GEYSER,
            BedrockForms.resolveBackend(player, true, true, { false }, { true }),
        )

        // Both installed: Floodgate throws LinkageError/RuntimeException -> falls back to standalone Geyser.
        assertEquals(
            BedrockForms.Backend.GEYSER,
            BedrockForms.resolveBackend(
                player,
                true,
                true,
                { throw NoClassDefFoundError("org/geysermc/floodgate/api/FloodgateApi") },
                { true },
            ),
        )

        // Standalone Geyser throws -> returns null cleanly so caller falls back to Java UI.
        assertNull(
            BedrockForms.resolveBackend(
                player,
                false,
                true,
                null,
                { throw IllegalStateException("Geyser not ready") },
            ),
        )
    }

    @Test
    fun `dispatchForm respects preferred bridge and falls back cleanly on failure`() {
        val geyserCalled = AtomicBoolean(false)
        val floodgateCalled = AtomicBoolean(false)
        val errorRef = AtomicReference<Throwable?>()

        // Preferred Floodgate succeeds -> Geyser never invoked.
        assertTrue(
            BedrockForms.dispatchForm(
                BedrockForms.Backend.FLOODGATE,
                true,
                true,
                { true },
                { geyserCalled.set(true); true },
                errorRef::set,
            ),
        )
        assertFalse(geyserCalled.get())
        assertNull(errorRef.get())

        // Standalone Geyser-Spigot only -> Floodgate never invoked, Geyser sends form.
        assertTrue(
            BedrockForms.dispatchForm(
                BedrockForms.Backend.GEYSER,
                false,
                true,
                { floodgateCalled.set(true); true },
                { true },
                errorRef::set,
            ),
        )
        assertFalse(floodgateCalled.get())
        assertNull(errorRef.get())

        // Floodgate throws -> falls back to Geyser and succeeds.
        assertTrue(
            BedrockForms.dispatchForm(
                BedrockForms.Backend.FLOODGATE,
                true,
                true,
                { throw RuntimeException("Floodgate bridge failure") },
                { true },
                errorRef::set,
            ),
        )
        assertNotNull(errorRef.get())

        // Preferred Geyser returns false -> falls back to Floodgate.
        errorRef.set(null)
        assertTrue(
            BedrockForms.dispatchForm(
                BedrockForms.Backend.GEYSER,
                true,
                true,
                { true },
                { false },
                errorRef::set,
            ),
        )

        // Neither bridge enabled -> returns false without invoking either.
        assertFalse(
            BedrockForms.dispatchForm(
                BedrockForms.Backend.FLOODGATE,
                false,
                false,
                { floodgateCalled.set(true); true },
                { geyserCalled.set(true); true },
                errorRef::set,
            ),
        )
        assertFalse(floodgateCalled.get())
        assertFalse(geyserCalled.get())
    }

    @Test
    fun `BedrockForms and CrossplaySupport load and run with zero optional crossplay classes on classpath`() {
        val mainClassesUrl = BedrockForms::class.java.protectionDomain.codeSource.location
        val blockingParent = object : ClassLoader(BedrockForms::class.java.classLoader) {
            override fun loadClass(name: String, resolve: Boolean): Class<*> {
                if (name.startsWith("org.geysermc.") || name.startsWith("com.viaversion.")) {
                    throw ClassNotFoundException("Blocked optional crossplay API in isolation test: $name")
                }
                return super.loadClass(name, resolve)
            }
        }
        // Child-first for FemItems classes so they resolve against blockingParent (without Geyser/Floodgate/Cumulus/ViaVersion).
        val isolated = object : URLClassLoader(arrayOf(mainClassesUrl), blockingParent) {
            override fun loadClass(name: String, resolve: Boolean): Class<*> {
                if (name.startsWith("dev.femitems.plugin.bedrock.") || name.startsWith("dev.femitems.plugin.crossplay.")) {
                    val already = findLoadedClass(name)
                    if (already != null) {
                        if (resolve) resolveClass(already)
                        return already
                    }
                    val loaded = findClass(name)
                    if (resolve) resolveClass(loaded)
                    return loaded
                }
                return super.loadClass(name, resolve)
            }
        }

        isolated.use { loader ->
            val bedrockClass = loader.loadClass("dev.femitems.plugin.bedrock.BedrockForms")
            assertEquals(false, bedrockClass.getMethod("hasFloodgate").invoke(null))
            assertEquals(false, bedrockClass.getMethod("hasGeyser").invoke(null))
            assertEquals(false, bedrockClass.getMethod("hasBedrockBridge").invoke(null))
            assertEquals(false, bedrockClass.getMethod("isCumulusAvailable").invoke(null))
            val floodgateProbe = bedrockClass.getMethod("probeFloodgate").invoke(null)
            assertEquals("NOT_INSTALLED", floodgateProbe.javaClass.getMethod("state").invoke(floodgateProbe).toString())
            val geyserProbe = bedrockClass.getMethod("probeGeyser").invoke(null)
            assertEquals("NOT_INSTALLED", geyserProbe.javaClass.getMethod("state").invoke(geyserProbe).toString())

            val crossplayClass = loader.loadClass("dev.femitems.plugin.crossplay.CrossplaySupport")
            val instance = crossplayClass.getField("INSTANCE").get(null)
            assertEquals(false, crossplayClass.getMethod("hasFloodgate").invoke(instance))
            assertEquals(false, crossplayClass.getMethod("hasGeyser").invoke(instance))
            assertEquals(false, crossplayClass.getMethod("hasViaVersion").invoke(instance))
            assertEquals(-1, crossplayClass.getMethod("protocolVersion", UUID::class.java).invoke(instance, UUID.randomUUID()))
            assertNull(crossplayClass.getMethod("protocolName", UUID::class.java).invoke(instance, UUID.randomUUID()))
            assertEquals("none", crossplayClass.getMethod("summary").invoke(instance))
            assertTrue(
                crossplayClass.getMethod("startupStatus").invoke(instance).toString().contains("Crossplay hooks"),
            )
            assertEquals(false, crossplayClass.getMethod("supportsHexColors", Int::class.javaPrimitiveType).invoke(instance, 578))
            assertEquals(true, crossplayClass.getMethod("supportsDialogs", Int::class.javaPrimitiveType).invoke(instance, 771))
        }
    }

    @Test
    fun `enabled toggle and legacy formatting work cleanly without a running server`() {
        assertTrue(BedrockForms.isEnabled())
        BedrockForms.setEnabled(false)
        assertFalse(BedrockForms.isEnabled())

        val colored = Component.text("Ruby Sword", TextColor.color(0xff7eb6))
        val legacySingle = BedrockForms.legacy(colored)
        assertTrue(legacySingle.contains("Ruby Sword"))
        assertFalse(legacySingle.contains("#ff7eb6"))

        val legacyLines = BedrockForms.legacy(listOf(Component.text("Line 1"), Component.text("Line 2")))
        assertEquals("Line 1\nLine 2", legacyLines)
    }
}
