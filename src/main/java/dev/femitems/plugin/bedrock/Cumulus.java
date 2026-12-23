package dev.femitems.plugin.bedrock;

import org.geysermc.cumulus.form.CustomForm;
import org.geysermc.cumulus.form.Form;
import org.geysermc.cumulus.form.ModalForm;
import org.geysermc.cumulus.form.SimpleForm;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/**
 * The only class that builds Cumulus forms. Only used through {@link BedrockForms}, after Floodgate
 * or standalone Geyser-Spigot is known to be enabled. Floodgate and Geyser API calls live in
 * {@link FloodgateForms} and {@link GeyserForms} respectively so either plugin can be absent without
 * causing a {@link NoClassDefFoundError}. Answers arrive on Floodgate/Geyser's own thread:
 * {@link BedrockForms} moves them to the player's scheduler.
 */
final class Cumulus {

    private Cumulus() {
    }

    static boolean isUsable() {
        SimpleForm.builder();
        return true;
    }

    static boolean simple(UUID player, String title, String content, List<String> buttons, IntConsumer onPick,
                          @Nullable Runnable onClose, @Nullable BedrockForms.Backend preferred,
                          boolean floodgateEnabled, boolean geyserEnabled,
                          @Nullable Consumer<Throwable> onError) {
        SimpleForm.Builder form = SimpleForm.builder().title(title).content(content);
        for (String button : buttons) form.button(button);
        form.validResultHandler(response -> onPick.accept(response.clickedButtonId()));
        if (onClose != null) form.closedOrInvalidResultHandler(onClose);
        return send(player, form.build(), preferred, floodgateEnabled, geyserEnabled, onError);
    }

    static boolean modal(UUID player, String title, String content, String yes, String no, Consumer<Boolean> onPick,
                         @Nullable Runnable onClose, @Nullable BedrockForms.Backend preferred,
                         boolean floodgateEnabled, boolean geyserEnabled,
                         @Nullable Consumer<Throwable> onError) {
        ModalForm.Builder form = ModalForm.builder().title(title).content(content).button1(yes).button2(no)
                .validResultHandler(response -> onPick.accept(response.clickedFirst()));
        if (onClose != null) form.closedOrInvalidResultHandler(onClose);
        return send(player, form.build(), preferred, floodgateEnabled, geyserEnabled, onError);
    }

    static boolean input(UUID player, String title, String label, String placeholder, String defaultText,
                         Consumer<String> onText, @Nullable Runnable onClose,
                         @Nullable BedrockForms.Backend preferred,
                         boolean floodgateEnabled, boolean geyserEnabled,
                         @Nullable Consumer<Throwable> onError) {
        CustomForm.Builder form = CustomForm.builder().title(title).input(label, placeholder, defaultText)
                .validResultHandler(response -> onText.accept(response.asInput(0)));
        if (onClose != null) form.closedOrInvalidResultHandler(onClose);
        return send(player, form.build(), preferred, floodgateEnabled, geyserEnabled, onError);
    }

    private static boolean send(UUID player, Form form, @Nullable BedrockForms.Backend preferred,
                                boolean floodgateEnabled, boolean geyserEnabled,
                                @Nullable Consumer<Throwable> onError) {
        return BedrockForms.dispatchForm(
                preferred,
                floodgateEnabled,
                geyserEnabled,
                floodgateEnabled ? () -> FloodgateForms.sendForm(player, form) : null,
                geyserEnabled ? () -> GeyserForms.sendForm(player, form) : null,
                onError
        );
    }
}
