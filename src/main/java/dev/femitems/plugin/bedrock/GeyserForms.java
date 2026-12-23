package dev.femitems.plugin.bedrock;

import org.geysermc.cumulus.form.Form;
import org.geysermc.geyser.api.GeyserApi;
import org.geysermc.geyser.api.connection.GeyserConnection;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/**
 * Isolated standalone Geyser-Spigot API bridge. Loaded only by {@link BedrockForms} / {@link Cumulus}
 * after the {@code Geyser-Spigot} plugin is confirmed enabled, so FemItems loads cleanly when Geyser
 * runs on a proxy or is not installed at all.
 */
final class GeyserForms {

    private static final UUID PROBE_UUID = new UUID(0L, 0L);

    private GeyserForms() {
    }

    static BedrockForms.ProbeResult probe() {
        GeyserApi api = GeyserApi.api();
        if (api == null) {
            return new BedrockForms.ProbeResult(BedrockForms.ProbeState.INITIALIZING, null);
        }
        api.isBedrockPlayer(PROBE_UUID);
        return new BedrockForms.ProbeResult(BedrockForms.ProbeState.READY, null);
    }

    static boolean isBedrock(UUID player) {
        GeyserApi api = GeyserApi.api();
        return api != null && api.isBedrockPlayer(player);
    }

    static boolean sendForm(UUID player, Form form) {
        GeyserApi api = GeyserApi.api();
        return api != null && api.sendForm(player, form);
    }

    static @Nullable String[] clientInfo(UUID player) {
        GeyserApi api = GeyserApi.api();
        if (api == null) return null;
        GeyserConnection connection = api.connectionByUuid(player);
        if (connection == null) return null;
        String platform = connection.platform() != null ? connection.platform().toString() : null;
        String input = connection.inputMode() != null ? connection.inputMode().toString() : null;
        return new String[]{platform, input};
    }
}
