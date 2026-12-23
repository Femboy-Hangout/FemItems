package dev.femitems.plugin.crossplay

import dev.femitems.plugin.bedrock.BedrockForms
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.TranslatableComponent
import net.kyori.adventure.text.TranslationArgument
import net.kyori.adventure.text.event.HoverEvent
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Bukkit
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Optional runtime integration for ViaVersion, Floodgate, standalone Geyser-Spigot, and Cumulus forms.
 *
 * Public signatures intentionally reference only JDK, Bukkit, Adventure, and [BedrockForms] types so this
 * class loads cleanly with zero `NoClassDefFoundError` when none of the optional crossplay plugins are
 * installed. Optional API classes live strictly in isolated bridge classes ([ViaVersionBridge],
 * `FloodgateForms`, `GeyserForms`, `Cumulus`) and are touched only after confirming the corresponding
 * plugin is enabled.
 */
object CrossplaySupport {
    /** Minecraft 1.16 (protocol 735): first Java version with RGB/hex chat colors. */
    const val PROTOCOL_HEX_COLORS = 735

    /** Minecraft 1.21.4 (protocol 769): first Java version with `item_model` item components. */
    const val PROTOCOL_ITEM_MODEL = 769

    /** Minecraft 1.21.6 (protocol 771): first Java version with native Dialog screens. */
    const val PROTOCOL_DIALOGS = 771

    @Volatile
    private var plugin: Plugin? = null

    private val warned = ConcurrentHashMap.newKeySet<String>()

    fun init(plugin: Plugin) {
        this.plugin = plugin
        warned.clear()
    }

    fun shutdown() {
        plugin = null
        warned.clear()
    }

    fun hasFloodgate(): Boolean = BedrockForms.hasFloodgate()
    fun hasGeyser(): Boolean = BedrockForms.hasGeyser()
    fun hasBedrockBridge(): Boolean = BedrockForms.hasBedrockBridge()
    fun hasViaVersion(): Boolean = isPluginEnabled("ViaVersion")

    fun bedrockBackend(player: Player): BedrockForms.Backend? = BedrockForms.backendOf(player)
    fun isBedrock(player: Player): Boolean = BedrockForms.isBedrock(player)
    fun formsAvailable(): Boolean = BedrockForms.isCumulusAvailable()

    /**
     * Returns the player's Java protocol version from ViaVersion, or `-1` when ViaVersion is
     * absent, initializing, or does not track this player (e.g. native server protocol).
     */
    fun protocolVersion(player: Player): Int = protocolVersion(player.uniqueId, player.name)

    fun protocolVersion(uuid: UUID): Int = protocolVersion(uuid, uuid.toString())

    private fun protocolVersion(uuid: UUID, label: String): Int {
        if (!hasViaVersion()) return -1
        return try {
            ViaVersionBridge.protocolVersion(uuid)
        } catch (error: Throwable) {
            warnOnce("viaversion-version", "ViaVersion protocol lookup failed for $label", error)
            -1
        }
    }

    /** Returns the ViaVersion protocol version name (e.g. `"1.21.4"`), or `null` when unavailable. */
    fun protocolName(player: Player): String? = protocolName(player.uniqueId, player.name)

    fun protocolName(uuid: UUID): String? = protocolName(uuid, uuid.toString())

    private fun protocolName(uuid: UUID, label: String): String? {
        if (!hasViaVersion()) return null
        return try {
            ViaVersionBridge.protocolName(uuid)
        } catch (error: Throwable) {
            warnOnce("viaversion-name", "ViaVersion version name lookup failed for $label", error)
            null
        }
    }

    /** Unknown or native protocol (`<= 0`) assumes current server capabilities. */
    fun supportsHexColors(protocol: Int): Boolean = protocol <= 0 || protocol >= PROTOCOL_HEX_COLORS
    fun supportsItemModel(protocol: Int): Boolean = protocol <= 0 || protocol >= PROTOCOL_ITEM_MODEL
    fun supportsDialogs(protocol: Int): Boolean = protocol <= 0 || protocol >= PROTOCOL_DIALOGS

    fun supportsHexColors(isBedrock: Boolean, protocol: Int): Boolean = !isBedrock && supportsHexColors(protocol)
    fun supportsItemModel(isBedrock: Boolean, protocol: Int): Boolean = !isBedrock && supportsItemModel(protocol)
    fun supportsDialogs(isBedrock: Boolean, protocol: Int): Boolean = !isBedrock && supportsDialogs(protocol)

    fun supportsHexColors(player: Player): Boolean = supportsHexColors(isBedrock(player), protocolVersion(player))
    fun supportsItemModel(player: Player): Boolean = supportsItemModel(isBedrock(player), protocolVersion(player))
    fun supportsDialogs(player: Player): Boolean = supportsDialogs(isBedrock(player), protocolVersion(player))

    /**
     * Downgrades Adventure RGB/hex colors to the nearest legacy named color when sending chat messages
     * to Bedrock players or pre-1.16 ViaVersion Java clients. Preserves click events, hover events,
     * decorations, and component structure.
     */
    fun adaptComponent(player: Player, component: Component): Component =
        if (supportsHexColors(player)) component else downgradeHexColors(component)

    fun adaptComponent(sender: CommandSender, component: Component): Component =
        if (sender is Player) adaptComponent(sender, component) else component

    /**
     * Recursively replaces any non-named RGB [net.kyori.adventure.text.format.TextColor] with its
     * nearest [NamedTextColor], preserving click events, hover events (downgrading `SHOW_TEXT` values
     * too), decorations, and translatable arguments.
     */
    fun downgradeHexColors(component: Component): Component {
        var result = component
        val style = result.style()
        var newStyle = style
        val color = style.color()
        if (color != null && color !is NamedTextColor) {
            newStyle = newStyle.color(NamedTextColor.nearestTo(color))
        }
        val hover = style.hoverEvent()
        if (hover != null && hover.action() == HoverEvent.Action.SHOW_TEXT) {
            val hoverComponent = hover.value() as? Component
            if (hoverComponent != null) {
                val downgradedHover = downgradeHexColors(hoverComponent)
                if (downgradedHover !== hoverComponent) {
                    newStyle = newStyle.hoverEvent(HoverEvent.showText(downgradedHover))
                }
            }
        }
        if (newStyle !== style) {
            result = result.style(newStyle)
        }
        if (result is TranslatableComponent) {
            val args = result.arguments()
            if (args.isNotEmpty()) {
                var argsChanged = false
                val mappedArgs = args.map { arg ->
                    val value = arg.value()
                    if (value is Component) {
                        val downgraded = downgradeHexColors(value)
                        if (downgraded !== value) {
                            argsChanged = true
                            TranslationArgument.component(downgraded)
                        } else {
                            arg
                        }
                    } else {
                        arg
                    }
                }
                if (argsChanged) {
                    result = result.arguments(mappedArgs)
                }
            }
        }
        val children = result.children()
        if (children.isNotEmpty()) {
            var childrenChanged = false
            val mappedChildren = children.map { child ->
                val downgraded = downgradeHexColors(child)
                if (downgraded !== child) childrenChanged = true
                downgraded
            }
            if (childrenChanged) {
                result = result.children(mappedChildren)
            }
        }
        return result
    }

    /** Probes every installed optional crossplay hook once at startup and returns a concise log line. */
    fun startupStatus(): String {
        val pm = runCatching { Bukkit.getServer()?.pluginManager }.getOrNull()
            ?: return "Crossplay hooks: unavailable (no plugin manager)."
        val working = ArrayList<String>()
        val initializing = ArrayList<String>()
        val broken = ArrayList<String>()

        fun versionOf(pluginName: String): String =
            pm.getPlugin(pluginName)?.pluginMeta?.version ?: "?"

        fun recordBedrockProbe(label: String, pluginName: String, probe: () -> BedrockForms.ProbeResult) {
            if (!pm.isPluginEnabled(pluginName)) return
            val tag = "$label ${versionOf(pluginName)}"
            val result = probe()
            when (result.state) {
                BedrockForms.ProbeState.READY -> working += tag
                BedrockForms.ProbeState.INITIALIZING -> initializing += tag
                BedrockForms.ProbeState.FAILED -> broken += "$tag (${result.detail ?: "failed"})"
                BedrockForms.ProbeState.NOT_INSTALLED -> Unit
            }
        }

        recordBedrockProbe("Floodgate", "floodgate", BedrockForms::probeFloodgate)
        recordBedrockProbe("Geyser", "Geyser-Spigot", BedrockForms::probeGeyser)

        if (pm.isPluginEnabled("ViaVersion")) {
            val tag = "ViaVersion ${versionOf("ViaVersion")}"
            try {
                if (ViaVersionBridge.probe()) working += tag else initializing += tag
            } catch (error: Throwable) {
                broken += "$tag (${error.javaClass.simpleName}: ${error.message})"
            }
        }

        val cumulusActive = hasBedrockBridge() && formsAvailable()
        return formatStartupStatus(working, initializing, broken, cumulusActive)
    }

    fun summary(): String = formatBackends(
        floodgate = hasFloodgate(),
        geyser = hasGeyser(),
        viaVersion = hasViaVersion(),
    )

    fun describeClient(player: Player): String {
        val backend = bedrockBackend(player)
        if (backend != null) {
            val info = BedrockForms.clientInfo(player, backend)
            return formatClientDescription(
                backend = backend,
                device = info?.getOrNull(0),
                inputMode = info?.getOrNull(1),
                protocol = -1,
                protocolName = null,
            )
        }
        return formatClientDescription(
            backend = null,
            device = null,
            inputMode = null,
            protocol = protocolVersion(player),
            protocolName = protocolName(player),
        )
    }

    internal fun formatBackends(floodgate: Boolean, geyser: Boolean, viaVersion: Boolean): String {
        val active = buildList {
            if (floodgate) add("Floodgate")
            if (geyser) add("Geyser")
            if (viaVersion) add("ViaVersion")
        }
        return if (active.isEmpty()) "none" else active.joinToString(" + ")
    }

    internal fun formatStartupStatus(
        working: List<String>,
        initializing: List<String>,
        broken: List<String>,
        cumulusActive: Boolean,
    ): String {
        if (working.isEmpty() && initializing.isEmpty() && broken.isEmpty()) {
            return "Crossplay hooks: none installed (running in native Paper/Folia mode)."
        }
        val parts = ArrayList<String>()
        if (working.isNotEmpty()) {
            val suffix = if (cumulusActive) " (Cumulus forms ready)" else ""
            parts += "active: ${working.joinToString(", ")}$suffix"
        }
        if (initializing.isNotEmpty()) {
            parts += "initializing: ${initializing.joinToString(", ")}"
        }
        if (broken.isNotEmpty()) {
            parts += "unavailable: ${broken.joinToString("; ")}"
        }
        return "Crossplay hooks ${parts.joinToString("; ")}."
    }

    internal fun formatClientDescription(
        backend: BedrockForms.Backend?,
        device: String?,
        inputMode: String?,
        protocol: Int,
        protocolName: String?,
    ): String {
        fun clean(raw: String?): String? =
            raw?.trim()?.takeIf { it.isNotEmpty() && !it.equals("UNKNOWN", ignoreCase = true) }

        if (backend != null) {
            val parts = listOfNotNull(backend.label(), clean(device), clean(inputMode))
            return "Bedrock (${parts.joinToString(", ")})"
        }
        val name = clean(protocolName)
        return when {
            name != null && protocol > 0 -> "Java ($name / protocol $protocol)"
            protocol > 0 -> "Java (protocol $protocol)"
            else -> "Java"
        }
    }

    private fun isPluginEnabled(name: String): Boolean =
        runCatching { Bukkit.getServer()?.pluginManager?.isPluginEnabled(name) == true }.getOrDefault(false)

    private fun warnOnce(key: String, message: String, error: Throwable?) {
        if (!warned.add(key)) return
        val logger = plugin?.logger ?: return
        logger.warning(if (error == null) message else "$message: $error")
    }
}
