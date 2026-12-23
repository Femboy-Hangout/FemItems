package dev.femitems.plugin.bedrock;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.logging.Level;

/**
 * Geyser/Floodgate forms (Cumulus) for Bedrock players: a native Bedrock screen instead of a chest menu or a wall of chat.
 * <p>
 * Supports Floodgate (preferred; also works behind Velocity/BungeeCord proxies) and falls back to standalone
 * {@code Geyser-Spigot} when Floodgate is not installed or does not recognize the player.
 * <p>
 * Every method returns {@code false} when no form could be sent (not a Bedrock player, neither Floodgate nor
 * Geyser-Spigot installed or knowing the player, forms turned off): the caller then shows the normal Java chest/chat
 * instead. So:
 * <pre>
 *   if (!BedrockForms.menu(plugin, player, title, content, buttons, null)) openChest(player);
 * </pre>
 * Answers run on the player's own thread (Folia-safe), only while they are still online.
 * <p>
 * Public signatures reference only JDK, Bukkit, and Adventure types. {@link FloodgateForms}, {@link GeyserForms},
 * and {@link Cumulus} are loaded strictly after the corresponding plugin is confirmed enabled, so FemItems loads
 * cleanly with zero {@link NoClassDefFoundError} when any or all optional Bedrock plugins are absent.
 */
public final class BedrockForms {

    /** One button: its text (may hold \n and § colours) and what it does when pressed. */
    public record Button(String text, Runnable action) {
    }

    /** Which Bedrock bridge recognized a player. */
    public enum Backend {
        FLOODGATE("Floodgate"),
        GEYSER("Geyser");

        private final String label;

        Backend(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /** Startup probe state for an optional Bedrock plugin hook. */
    public enum ProbeState {
        NOT_INSTALLED,
        READY,
        INITIALIZING,
        FAILED
    }

    /** Result of probing an optional Bedrock plugin hook at startup. */
    public record ProbeResult(ProbeState state, @Nullable String detail) {
    }

    /** Off with the config's {@code bedrock-forms: false}: everyone gets the Java menus. */
    private static volatile boolean enabled = true;

    private BedrockForms() {
    }

    public static void setEnabled(boolean on) {
        enabled = on;
    }

    public static boolean isEnabled() {
        return enabled;
    }

    public static boolean hasFloodgate() {
        return isPluginEnabled("floodgate");
    }

    public static boolean hasGeyser() {
        return isPluginEnabled("Geyser-Spigot");
    }

    public static boolean hasBedrockBridge() {
        return hasFloodgate() || hasGeyser();
    }

    /**
     * Detects which Bedrock bridge recognizes {@code player}, checking Floodgate first (works behind proxies)
     * and falling back to standalone {@code Geyser-Spigot}. Returns {@code null} for Java players or when no
     * Bedrock bridge is installed.
     */
    public static @Nullable Backend backendOf(Player player) {
        boolean floodgate = hasFloodgate();
        boolean geyser = hasGeyser();
        if (!floodgate && !geyser) return null;
        return resolveBackend(
                player.getUniqueId(),
                floodgate,
                geyser,
                floodgate ? uuid -> FloodgateForms.isBedrock(uuid) : null,
                geyser ? uuid -> GeyserForms.isBedrock(uuid) : null
        );
    }

    /** True when either Floodgate or standalone Geyser-Spigot recognizes {@code player} as a Bedrock player. */
    public static boolean isBedrock(Player player) {
        return backendOf(player) != null;
    }

    /** True when this player gets forms: forms are on and Floodgate or standalone Geyser-Spigot knows them as Bedrock. */
    public static boolean canUse(Player player) {
        return enabled && backendOf(player) != null;
    }

    /** True when a Bedrock bridge is enabled and Cumulus form classes are available on the runtime classpath. */
    public static boolean isCumulusAvailable() {
        if (!hasBedrockBridge()) return false;
        try {
            return Cumulus.isUsable();
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Probes Floodgate once for startup diagnostics without leaking Floodgate classes when absent. */
    public static ProbeResult probeFloodgate() {
        if (!hasFloodgate()) return new ProbeResult(ProbeState.NOT_INSTALLED, null);
        try {
            return FloodgateForms.probe();
        } catch (Throwable t) {
            return new ProbeResult(ProbeState.FAILED, t.getClass().getSimpleName() + ": " + t.getMessage());
        }
    }

    /** Probes standalone Geyser-Spigot once for startup diagnostics without leaking Geyser classes when absent. */
    public static ProbeResult probeGeyser() {
        if (!hasGeyser()) return new ProbeResult(ProbeState.NOT_INSTALLED, null);
        try {
            return GeyserForms.probe();
        } catch (Throwable t) {
            return new ProbeResult(ProbeState.FAILED, t.getClass().getSimpleName() + ": " + t.getMessage());
        }
    }

    /** Optional device/platform and input-mode labels for diagnostics ({@code [device, inputMode]} or {@code null}). */
    public static @Nullable String[] clientInfo(Player player, Backend backend) {
        try {
            return switch (backend) {
                case FLOODGATE -> hasFloodgate() ? FloodgateForms.clientInfo(player.getUniqueId()) : null;
                case GEYSER -> hasGeyser() ? GeyserForms.clientInfo(player.getUniqueId()) : null;
            };
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * A list of buttons (a chest menu's replacement). {@code onClose}: the player closed the form without picking
     * (may be null).
     */
    public static boolean menu(Plugin plugin, Player player, String title, String content, List<Button> buttons,
                               @Nullable Runnable onClose) {
        if (!enabled) return false;
        boolean floodgate = hasFloodgate();
        boolean geyser = hasGeyser();
        if (!floodgate && !geyser) return false;
        Backend backend = resolveBackend(
                player.getUniqueId(),
                floodgate,
                geyser,
                floodgate ? uuid -> FloodgateForms.isBedrock(uuid) : null,
                geyser ? uuid -> GeyserForms.isBedrock(uuid) : null
        );
        if (backend == null) return false;
        AtomicReference<Throwable> lastError = new AtomicReference<>();
        try {
            boolean sent = Cumulus.simple(
                    player.getUniqueId(),
                    title,
                    content,
                    buttons.stream().map(Button::text).toList(),
                    i -> run(plugin, player, buttons.get(i).action()),
                    onClose == null ? null : () -> run(plugin, player, onClose),
                    backend,
                    floodgate,
                    geyser,
                    lastError::set
            );
            if (!sent && lastError.get() != null) {
                plugin.getLogger().log(Level.WARNING, "Couldn't send a Bedrock form; showing the Java menu", lastError.get());
            }
            return sent;
        } catch (Throwable t) {
            plugin.getLogger().log(Level.WARNING, "Couldn't send a Bedrock form; showing the Java menu", t);
            return false;
        }
    }

    /** Two buttons (a yes/no confirm screen). {@code onNo} also runs when the form is closed (may be null). */
    public static boolean confirm(Plugin plugin, Player player, String title, String content, String yes, String no,
                                  Runnable onYes, @Nullable Runnable onNo) {
        if (!enabled) return false;
        boolean floodgate = hasFloodgate();
        boolean geyser = hasGeyser();
        if (!floodgate && !geyser) return false;
        Backend backend = resolveBackend(
                player.getUniqueId(),
                floodgate,
                geyser,
                floodgate ? uuid -> FloodgateForms.isBedrock(uuid) : null,
                geyser ? uuid -> GeyserForms.isBedrock(uuid) : null
        );
        if (backend == null) return false;
        AtomicReference<Throwable> lastError = new AtomicReference<>();
        try {
            boolean sent = Cumulus.modal(
                    player.getUniqueId(),
                    title,
                    content,
                    yes,
                    no,
                    first -> run(plugin, player, first ? onYes : (onNo == null ? () -> { } : onNo)),
                    onNo == null ? null : () -> run(plugin, player, onNo),
                    backend,
                    floodgate,
                    geyser,
                    lastError::set
            );
            if (!sent && lastError.get() != null) {
                plugin.getLogger().log(Level.WARNING, "Couldn't send a Bedrock form; showing the Java menu", lastError.get());
            }
            return sent;
        } catch (Throwable t) {
            plugin.getLogger().log(Level.WARNING, "Couldn't send a Bedrock form; showing the Java menu", t);
            return false;
        }
    }

    /**
     * One text field (a sign prompt's replacement). {@code onText} gets what was typed (maybe empty);
     * {@code onClose} runs when the form is closed without sending (may be null).
     */
    public static boolean input(Plugin plugin, Player player, String title, String label, String placeholder,
                                String defaultText, Consumer<String> onText, @Nullable Runnable onClose) {
        if (!enabled) return false;
        boolean floodgate = hasFloodgate();
        boolean geyser = hasGeyser();
        if (!floodgate && !geyser) return false;
        Backend backend = resolveBackend(
                player.getUniqueId(),
                floodgate,
                geyser,
                floodgate ? uuid -> FloodgateForms.isBedrock(uuid) : null,
                geyser ? uuid -> GeyserForms.isBedrock(uuid) : null
        );
        if (backend == null) return false;
        AtomicReference<Throwable> lastError = new AtomicReference<>();
        try {
            boolean sent = Cumulus.input(
                    player.getUniqueId(),
                    title,
                    label,
                    placeholder,
                    defaultText,
                    text -> run(plugin, player, () -> onText.accept(text == null ? "" : text)),
                    onClose == null ? null : () -> run(plugin, player, onClose),
                    backend,
                    floodgate,
                    geyser,
                    lastError::set
            );
            if (!sent && lastError.get() != null) {
                plugin.getLogger().log(Level.WARNING, "Couldn't send a Bedrock form; showing the Java prompt", lastError.get());
            }
            return sent;
        } catch (Throwable t) {
            plugin.getLogger().log(Level.WARNING, "Couldn't send a Bedrock form; showing the Java prompt", t);
            return false;
        }
    }

    /** A long text in a scrollable form with one close button (instead of a wall of chat). */
    public static boolean text(Plugin plugin, Player player, String title, String body, String closeButton) {
        return menu(plugin, player, title, body, List.of(new Button(closeButton, () -> { })), null);
    }

    /** Adventure text (MiniMessage output etc.) as the § colour codes forms understand. */
    public static String legacy(Component component) {
        return LegacyComponentSerializer.legacySection().serialize(component);
    }

    /** Several lines (e.g. an item's lore) as one form text. */
    public static String legacy(List<Component> lines) {
        StringBuilder out = new StringBuilder();
        for (Component line : lines) {
            if (!out.isEmpty()) out.append('\n');
            out.append(legacy(line));
        }
        return out.toString();
    }

    /** Pure resolution logic (unit-tested directly without requiring a running Bukkit server). */
    static @Nullable Backend resolveBackend(
            UUID uuid,
            boolean floodgateEnabled,
            boolean geyserEnabled,
            @Nullable Predicate<UUID> floodgateCheck,
            @Nullable Predicate<UUID> geyserCheck
    ) {
        if (floodgateEnabled && floodgateCheck != null) {
            try {
                if (floodgateCheck.test(uuid)) return Backend.FLOODGATE;
            } catch (Throwable ignored) {
                // Fall back to Geyser-Spigot if installed.
            }
        }
        if (geyserEnabled && geyserCheck != null) {
            try {
                if (geyserCheck.test(uuid)) return Backend.GEYSER;
            } catch (Throwable ignored) {
                // Geyser API unavailable; fall back to Java UI.
            }
        }
        return null;
    }

    /** Pure dispatch logic: tries the preferred bridge first, falling back to the other enabled bridge on failure. */
    static boolean dispatchForm(
            @Nullable Backend preferred,
            boolean floodgateEnabled,
            boolean geyserEnabled,
            @Nullable BooleanSupplier floodgateSend,
            @Nullable BooleanSupplier geyserSend,
            @Nullable Consumer<Throwable> onError
    ) {
        if (preferred == Backend.GEYSER) {
            if (trySend(geyserEnabled, geyserSend, onError)) return true;
            return trySend(floodgateEnabled, floodgateSend, onError);
        }
        if (trySend(floodgateEnabled, floodgateSend, onError)) return true;
        return trySend(geyserEnabled, geyserSend, onError);
    }

    private static boolean trySend(boolean bridgeEnabled, @Nullable BooleanSupplier sender, @Nullable Consumer<Throwable> onError) {
        if (!bridgeEnabled || sender == null) return false;
        try {
            return sender.getAsBoolean();
        } catch (Throwable t) {
            if (onError != null) onError.accept(t);
            return false;
        }
    }

    private static boolean isPluginEnabled(String name) {
        try {
            return Bukkit.getServer() != null && Bukkit.getPluginManager().isPluginEnabled(name);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Runs a form answer on the player's thread, only while they're online. */
    private static void run(Plugin plugin, Player player, Runnable action) {
        player.getScheduler().run(plugin, task -> {
            if (player.isOnline()) action.run();
        }, null);
    }
}
