package dev.femitems.plugin.bedrock;

import org.geysermc.cumulus.form.CustomForm;
import org.geysermc.cumulus.form.ModalForm;
import org.geysermc.cumulus.form.SimpleForm;
import org.geysermc.floodgate.api.FloodgateApi;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/**
 * The only class that touches Floodgate and Cumulus. Only used through {@link BedrockForms}, after Floodgate is
 * known to be enabled. Answers arrive on Floodgate's own thread: {@link BedrockForms} moves them to the player's.
 * The same class is in every Fem plugin; keep them alike.
 */
final class Cumulus {

    private Cumulus() {
    }

    static boolean isBedrock(UUID player) {
        return FloodgateApi.getInstance().isFloodgatePlayer(player);
    }

    static boolean simple(UUID player, String title, String content, List<String> buttons, IntConsumer onPick,
                          @Nullable Runnable onClose) {
        SimpleForm.Builder form = SimpleForm.builder().title(title).content(content);
        for (String button : buttons) form.button(button);
        form.validResultHandler(response -> onPick.accept(response.clickedButtonId()));
        if (onClose != null) form.closedOrInvalidResultHandler(onClose);
        return FloodgateApi.getInstance().sendForm(player, form.build());
    }

    static boolean modal(UUID player, String title, String content, String yes, String no, Consumer<Boolean> onPick,
                         @Nullable Runnable onClose) {
        ModalForm.Builder form = ModalForm.builder().title(title).content(content).button1(yes).button2(no)
                .validResultHandler(response -> onPick.accept(response.clickedFirst()));
        if (onClose != null) form.closedOrInvalidResultHandler(onClose);
        return FloodgateApi.getInstance().sendForm(player, form.build());
    }

    static boolean input(UUID player, String title, String label, String placeholder, String defaultText,
                         Consumer<String> onText, @Nullable Runnable onClose) {
        CustomForm.Builder form = CustomForm.builder().title(title).input(label, placeholder, defaultText)
                .validResultHandler(response -> onText.accept(response.asInput(0)));
        if (onClose != null) form.closedOrInvalidResultHandler(onClose);
        return FloodgateApi.getInstance().sendForm(player, form.build());
    }
}
