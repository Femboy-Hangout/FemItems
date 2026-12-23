package dev.femitems.plugin.crossplay

import dev.femitems.plugin.bedrock.BedrockForms
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.TranslatableComponent
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.event.HoverEvent
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class CrossplaySupportTest {

    private fun assertOnlyNamedColors(component: Component) {
        val color = component.style().color()
        if (color != null) {
            assertTrue(
                color is NamedTextColor,
                "Expected legacy NamedTextColor after downgrade, got ${color.asHexString()} on $component",
            )
        }
        val hover = component.style().hoverEvent()
        if (hover != null && hover.action() == HoverEvent.Action.SHOW_TEXT) {
            (hover.value() as? Component)?.let(::assertOnlyNamedColors)
        }
        if (component is TranslatableComponent) {
            for (arg in component.arguments()) {
                (arg.value() as? Component)?.let(::assertOnlyNamedColors)
            }
        }
        for (child in component.children()) {
            assertOnlyNamedColors(child)
        }
    }

    @Test
    fun `CrossplaySupport signatures leak no Geyser, Floodgate, Cumulus, or ViaVersion types`() {
        for (method in CrossplaySupport::class.java.declaredMethods) {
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
    fun `protocol capability checks handle older, modern, unknown, and Bedrock clients`() {
        // Unknown / native (-1 or 0) assumes current server capabilities.
        assertTrue(CrossplaySupport.supportsHexColors(-1))
        assertTrue(CrossplaySupport.supportsItemModel(-1))
        assertTrue(CrossplaySupport.supportsDialogs(-1))
        assertTrue(CrossplaySupport.supportsHexColors(0))
        assertTrue(CrossplaySupport.supportsDialogs(0))

        // 1.15.2 (578) predates RGB hex colors (735), item_model (769), and Dialogs (771).
        assertFalse(CrossplaySupport.supportsHexColors(578))
        assertFalse(CrossplaySupport.supportsItemModel(578))
        assertFalse(CrossplaySupport.supportsDialogs(578))
        assertFalse(CrossplaySupport.supportsHexColors(734))

        // 1.16 (735) has RGB hex colors, not item_model or Dialogs.
        assertTrue(CrossplaySupport.supportsHexColors(735))
        assertFalse(CrossplaySupport.supportsItemModel(735))
        assertFalse(CrossplaySupport.supportsDialogs(735))

        // 1.21.4 (769) and 1.21.5 (770) have item_model, not Dialogs (1.21.6 = 771).
        assertTrue(CrossplaySupport.supportsHexColors(769))
        assertTrue(CrossplaySupport.supportsItemModel(769))
        assertFalse(CrossplaySupport.supportsDialogs(769))
        assertFalse(CrossplaySupport.supportsDialogs(770))

        // 1.21.6 (771) and 26.x (775+) support everything.
        assertTrue(CrossplaySupport.supportsHexColors(771))
        assertTrue(CrossplaySupport.supportsItemModel(771))
        assertTrue(CrossplaySupport.supportsDialogs(771))
        assertTrue(CrossplaySupport.supportsDialogs(775))

        // Bedrock players never receive Java RGB hex, item_model, or Java Dialog screens.
        assertFalse(CrossplaySupport.supportsHexColors(isBedrock = true, protocol = -1))
        assertFalse(CrossplaySupport.supportsItemModel(isBedrock = true, protocol = 775))
        assertFalse(CrossplaySupport.supportsDialogs(isBedrock = true, protocol = 775))
        assertTrue(CrossplaySupport.supportsDialogs(isBedrock = false, protocol = 771))
    }

    @Test
    fun `downgradeHexColors maps RGB colors to nearest named colors while preserving click and hover events`() {
        val hover = HoverEvent.showText(Component.text("Click to fill in /femitems reload", TextColor.color(0xc084fc)))
        val click = ClickEvent.suggestCommand("/femitems reload")
        val rich = MiniMessage.miniMessage()
            .deserialize("<gradient:#ff7eb6:#c084fc>FemItems</gradient> <color:#7ee8a2><bold>Ready</bold></color>")
            .clickEvent(click)
            .hoverEvent(hover)

        val downgraded = CrossplaySupport.downgradeHexColors(rich)
        assertOnlyNamedColors(downgraded)
        assertEquals(
            "FemItems Ready",
            PlainTextComponentSerializer.plainText().serialize(downgraded),
        )
        assertEquals(click, downgraded.clickEvent(), "ClickEvent must survive RGB downgrade")
        assertNotNull(downgraded.hoverEvent(), "HoverEvent must survive RGB downgrade")

        val translatable = Component.translatable(
            "chat.type.text",
            Component.text("Pink", TextColor.color(0xff7eb6)).decorate(TextDecoration.BOLD),
        )
        val downgradedTranslatable = CrossplaySupport.downgradeHexColors(translatable) as TranslatableComponent
        assertOnlyNamedColors(downgradedTranslatable)
        val argComponent = downgradedTranslatable.arguments().single().value() as Component
        assertTrue(argComponent.hasDecoration(TextDecoration.BOLD))

        // Fast path: named-only components stay untouched.
        val plainNamed = Component.text("Already legacy", NamedTextColor.GOLD)
        assertSame(plainNamed, CrossplaySupport.downgradeHexColors(plainNamed))
    }

    @Test
    fun `backend summaries, client descriptions, and startup diagnostics format cleanly`() {
        assertEquals("none", CrossplaySupport.formatBackends(floodgate = false, geyser = false, viaVersion = false))
        assertEquals(
            "Floodgate + Geyser + ViaVersion",
            CrossplaySupport.formatBackends(floodgate = true, geyser = true, viaVersion = true),
        )
        assertEquals("Geyser", CrossplaySupport.formatBackends(floodgate = false, geyser = true, viaVersion = false))
        assertEquals("ViaVersion", CrossplaySupport.formatBackends(floodgate = false, geyser = false, viaVersion = true))

        assertEquals("Java", CrossplaySupport.formatClientDescription(null, null, null, -1, null))
        assertEquals("Java (1.21.4 / protocol 769)", CrossplaySupport.formatClientDescription(null, null, null, 769, "1.21.4"))
        assertEquals("Java (protocol 578)", CrossplaySupport.formatClientDescription(null, null, null, 578, null))
        assertEquals(
            "Bedrock (Floodgate, ANDROID, TOUCH)",
            CrossplaySupport.formatClientDescription(BedrockForms.Backend.FLOODGATE, "ANDROID", "TOUCH", -1, null),
        )
        assertEquals(
            "Bedrock (Geyser, WIN32)",
            CrossplaySupport.formatClientDescription(BedrockForms.Backend.GEYSER, "WIN32", "UNKNOWN", -1, null),
        )

        assertEquals(
            "Crossplay hooks: none installed (running in native Paper/Folia mode).",
            CrossplaySupport.formatStartupStatus(emptyList(), emptyList(), emptyList(), cumulusActive = false),
        )
        assertEquals(
            "Crossplay hooks active: Geyser 2.12.2, ViaVersion 5.13.2 (Cumulus forms ready).",
            CrossplaySupport.formatStartupStatus(
                listOf("Geyser 2.12.2", "ViaVersion 5.13.2"),
                emptyList(),
                emptyList(),
                cumulusActive = true,
            ),
        )
        assertEquals(
            "Crossplay hooks active: ViaVersion 5.13.2; initializing: Geyser 2.12.2.",
            CrossplaySupport.formatStartupStatus(
                listOf("ViaVersion 5.13.2"),
                listOf("Geyser 2.12.2"),
                emptyList(),
                cumulusActive = false,
            ),
        )
        assertEquals(
            "Crossplay hooks unavailable: Floodgate 2.2.4 (NoSuchMethodError: boom).",
            CrossplaySupport.formatStartupStatus(
                emptyList(),
                emptyList(),
                listOf("Floodgate 2.2.4 (NoSuchMethodError: boom)"),
                cumulusActive = false,
            ),
        )
    }
}
