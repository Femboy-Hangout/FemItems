package dev.femitems.plugin.bedrock

import dev.femitems.plugin.crossplay.CrossplaySupport
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin

/** FemItems' small helpers around [BedrockForms]: button texts and long chat texts. */
object BedrockTexts {
    val CLOSE: String get() = dev.femitems.plugin.MessageTexts.words("menus.close")
    val BACK: String get() = dev.femitems.plugin.MessageTexts.words("menus.back")

    /**
     * A button's text: [name] on line 1, an optional short [detail] in dark gray on line 2. White is dropped from the
     * name: Bedrock buttons are light, so white text would be hard to read there.
     */
    fun button(name: Component, detail: String? = null): String =
        BedrockForms.legacy(name).replace("§f", "").replace("§F", "") + (detail?.let { "\n§8$it" } ?: "")

    /** A menu icon's name as a button text, with [detail] under it. */
    fun button(icon: ItemStack, detail: String? = null): String = button(icon.effectiveName(), detail)

    fun plain(text: Component): String = PlainTextComponentSerializer.plainText().serialize(text)

    /**
     * A long text: a form for a Bedrock player, the [chat] message for everyone else (Java, console),
     * downgrading RGB/hex colors automatically for pre-1.16 ViaVersion Java clients or Bedrock chat fallback.
     * [form] builds the form's text (often the same message with one entry per line).
     */
    fun sendLong(plugin: Plugin, sender: CommandSender, title: String, chat: Component, form: () -> Component = { chat }) {
        if (sender is Player && BedrockForms.canUse(sender) && BedrockForms.text(plugin, sender, title, BedrockForms.legacy(form()), CLOSE)) return
        sender.sendMessage(CrossplaySupport.adaptComponent(sender, chat))
    }
}
