package dev.femitems.plugin.bedrock;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.function.Consumer;

/**
 * Geyser forms (Cumulus) for Bedrock players: a native Bedrock screen instead of a chest menu or a wall of chat.
 * <p>
 * Every method returns {@code false} when no form could be sent (not a Bedrock player, Floodgate missing or
 * not knowing the player, forms turned off): the caller then shows the normal Java chest/chat instead. So:
 * <pre>
 *   if (!BedrockForms.menu(plugin, player, title, content, buttons, null)) openChest(player);
 * </pre>
 * Answers run on the player's own thread (Folia-safe), only while they are still online.
 * <p>
 * Only {@link Cumulus} touches Floodgate/Cumulus classes, and only after Floodgate is known to be enabled, so this
 * plugin loads fine without Floodgate. The same class is in every Fem plugin; keep them alike.
 */
public final class BedrockForms {

    /** One button: its text (may hold \n and § colours) and what it does when pressed. */
    public record Button(String text, Runnable action) {
    }

    /** Off with the config's {@code bedrock-forms: false}: everyone gets the Java menus. */
    private static volatile boolean enabled = true;

    private BedrockForms() {
    }

    public static void setEnabled(boolean on) {
        enabled = on;
    }

    /** True when this player gets forms: forms are on, Floodgate is enabled here and knows them as a Bedrock player. */
    public static boolean canUse(Player player) {
        if (!enabled || !Bukkit.getPluginManager().isPluginEnabled("floodgate")) return false;
        try {
            return Cumulus.isBedrock(player.getUniqueId());
        } catch (Throwable t) { // Floodgate API changed or missing classes: Java menus it is
            return false;
        }
    }

    /**
     * A list of buttons (a chest menu's replacement). {@code onClose}: the player closed the form without picking
     * (may be null).
     */
    public static boolean menu(Plugin plugin, Player player, String title, String content, List<Button> buttons,
                               @Nullable Runnable onClose) {
        if (!canUse(player)) return false;
        try {
            return Cumulus.simple(player.getUniqueId(), title, content, buttons.stream().map(Button::text).toList(),
                    i -> run(plugin, player, buttons.get(i).action()), onClose == null ? null : () -> run(plugin, player, onClose));
        } catch (Throwable t) {
            plugin.getLogger().log(java.util.logging.Level.WARNING, "Couldn't send a Bedrock form; showing the Java menu", t);
            return false;
        }
    }

    /** Two buttons (a yes/no confirm screen). {@code onNo} also runs when the form is closed (may be null). */
    public static boolean confirm(Plugin plugin, Player player, String title, String content, String yes, String no,
                                  Runnable onYes, @Nullable Runnable onNo) {
        if (!canUse(player)) return false;
        try {
            return Cumulus.modal(player.getUniqueId(), title, content, yes, no,
                    first -> run(plugin, player, first ? onYes : (onNo == null ? () -> { } : onNo)),
                    onNo == null ? null : () -> run(plugin, player, onNo));
        } catch (Throwable t) {
            plugin.getLogger().log(java.util.logging.Level.WARNING, "Couldn't send a Bedrock form; showing the Java menu", t);
            return false;
        }
    }

    /**
     * One text field (a sign prompt's replacement). {@code onText} gets what was typed (maybe empty);
     * {@code onClose} runs when the form is closed without sending (may be null).
     */
    public static boolean input(Plugin plugin, Player player, String title, String label, String placeholder,
                                String defaultText, Consumer<String> onText, @Nullable Runnable onClose) {
        if (!canUse(player)) return false;
        try {
            return Cumulus.input(player.getUniqueId(), title, label, placeholder, defaultText,
                    text -> run(plugin, player, () -> onText.accept(text == null ? "" : text)),
                    onClose == null ? null : () -> run(plugin, player, onClose));
        } catch (Throwable t) {
            plugin.getLogger().log(java.util.logging.Level.WARNING, "Couldn't send a Bedrock form; showing the Java prompt", t);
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

    /** Runs a form answer on the player's thread, only while they're online. */
    private static void run(Plugin plugin, Player player, Runnable action) {
        player.getScheduler().run(plugin, task -> {
            if (player.isOnline()) action.run();
        }, null);
    }
}
