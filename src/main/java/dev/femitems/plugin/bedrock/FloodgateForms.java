package dev.femitems.plugin.bedrock;

import org.geysermc.cumulus.form.Form;
import org.geysermc.floodgate.api.FloodgateApi;
import org.geysermc.floodgate.api.player.FloodgatePlayer;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/**
 * Isolated Floodgate API bridge. Loaded only by {@link BedrockForms} / {@link Cumulus} after the
 * {@code floodgate} plugin is confirmed enabled, so FemItems loads cleanly when Floodgate is absent.
 */
final class FloodgateForms {

    private static final UUID PROBE_UUID = new UUID(0L, 0L);

    private FloodgateForms() {
    }

    static BedrockForms.ProbeResult probe() {
        FloodgateApi api = FloodgateApi.getInstance();
        if (api == null) {
            return new BedrockForms.ProbeResult(BedrockForms.ProbeState.INITIALIZING, null);
        }
        api.isFloodgatePlayer(PROBE_UUID);
        return new BedrockForms.ProbeResult(BedrockForms.ProbeState.READY, null);
    }

    static boolean isBedrock(UUID player) {
        FloodgateApi api = FloodgateApi.getInstance();
        return api != null && api.isFloodgatePlayer(player);
    }

    static boolean sendForm(UUID player, Form form) {
        FloodgateApi api = FloodgateApi.getInstance();
        return api != null && api.sendForm(player, form);
    }

    static @Nullable String[] clientInfo(UUID player) {
        FloodgateApi api = FloodgateApi.getInstance();
        if (api == null) return null;
        FloodgatePlayer floodgatePlayer = api.getPlayer(player);
        if (floodgatePlayer == null) return null;
        String device = floodgatePlayer.getDeviceOs() != null ? floodgatePlayer.getDeviceOs().toString() : null;
        String input = floodgatePlayer.getInputMode() != null ? floodgatePlayer.getInputMode().toString() : null;
        return new String[]{device, input};
    }
}
