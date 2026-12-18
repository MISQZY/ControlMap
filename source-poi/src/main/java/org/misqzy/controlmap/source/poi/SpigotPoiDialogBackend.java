package org.misqzy.controlmap.source.poi;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.logging.Level;
import java.util.logging.Logger;

import net.md_5.bungee.api.chat.BaseComponent;
import net.md_5.bungee.api.chat.ClickEvent;
import net.md_5.bungee.api.chat.TextComponent;
import net.md_5.bungee.api.dialog.ConfirmationDialog;
import net.md_5.bungee.api.dialog.Dialog;
import net.md_5.bungee.api.dialog.DialogBase;
import net.md_5.bungee.api.dialog.MultiActionDialog;
import net.md_5.bungee.api.dialog.action.Action;
import net.md_5.bungee.api.dialog.action.ActionButton;
import net.md_5.bungee.api.dialog.action.RunCommandAction;
import net.md_5.bungee.api.dialog.action.StaticAction;
import net.md_5.bungee.api.dialog.body.DialogBody;
import net.md_5.bungee.api.dialog.body.PlainMessageBody;
import net.md_5.bungee.api.dialog.input.DialogInput;
import net.md_5.bungee.api.dialog.input.InputOption;
import net.md_5.bungee.api.dialog.input.SingleOptionInput;
import net.md_5.bungee.api.dialog.input.TextInput;
import org.bukkit.entity.Player;
import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.source.poi.PoiDialogSpec.BodyElement;
import org.misqzy.controlmap.source.poi.PoiDialogSpec.ButtonSpec;
import org.misqzy.controlmap.source.poi.PoiDialogSpec.ConfirmScreen;
import org.misqzy.controlmap.source.poi.PoiDialogSpec.InputField;
import org.misqzy.controlmap.source.poi.PoiDialogSpec.ItemBody;
import org.misqzy.controlmap.source.poi.PoiDialogSpec.MultiActionScreen;
import org.misqzy.controlmap.source.poi.PoiDialogSpec.OptionChoice;
import org.misqzy.controlmap.source.poi.PoiDialogSpec.OptionField;
import org.misqzy.controlmap.source.poi.PoiDialogSpec.PlainBody;
import org.misqzy.controlmap.source.poi.PoiDialogSpec.Screen;
import org.misqzy.controlmap.source.poi.PoiDialogSpec.TextField;

/**
 * Native Spigot 1.21.6+ Dialog API renderer using {@code net.md_5.bungee.api.dialog.*}
 * and {@link Player#showDialog(Dialog)}.
 */
final class SpigotPoiDialogBackend implements PoiDialogSpec.Backend {
    private final Logger logger;
    private volatile boolean disabled;

    SpigotPoiDialogBackend(Logger logger) {
        this.logger = logger;
    }

    @Override
    public String name() {
        return "spigot-dialog";
    }

    @Override
    public boolean isSupported(Player player) {
        if (disabled) {
            return false;
        }
        try {
            Player.class.getMethod("showDialog", Dialog.class);
            return true;
        } catch (NoSuchMethodException | LinkageError ignored) {
            disabled = true;
            return false;
        }
    }

    @Override
    public boolean show(Player player, Screen screen) {
        if (!isSupported(player)) {
            return false;
        }
        try {
            Dialog dialog = buildDialog(screen);
            player.showDialog(dialog);
            return true;
        } catch (UnsupportedOperationException | LinkageError unsupported) {
            disabled = true;
            logger.log(Level.FINE, "Spigot Dialog API is not implemented on this server; falling back", unsupported);
            return false;
        } catch (RuntimeException failure) {
            logger.log(Level.FINE, "Spigot Dialog API invocation failed; falling back", failure);
            return false;
        }
    }

    static Dialog buildDialog(Screen screen) {
        DialogBase base = new DialogBase(text(screen.title()))
                .canCloseWithEscape(true)
                .pause(false);

        if (!screen.body().isEmpty()) {
            List<DialogBody> bodies = new ArrayList<>(screen.body().size());
            for (BodyElement element : screen.body()) {
                if (element instanceof PlainBody plain) {
                    bodies.add(new PlainMessageBody(text(plain.text()), Math.clamp(plain.width(), 1, 1024)));
                } else if (element instanceof ItemBody item && item.description() != null && !item.description().isBlank()) {
                    bodies.add(new PlainMessageBody(text(item.description()), Math.clamp(item.descriptionWidth(), 1, 1024)));
                }
            }
            if (!bodies.isEmpty()) {
                base.body(bodies);
            }
        }

        if (!screen.inputs().isEmpty()) {
            List<DialogInput> inputs = new ArrayList<>(screen.inputs().size());
            for (InputField field : screen.inputs()) {
                inputs.add(toDialogInput(field));
            }
            base.inputs(inputs);
        }

        if (screen instanceof ConfirmScreen confirm) {
            ActionButton yes = Objects.requireNonNull(toButton(confirm.yesAction()), "yesAction requires a command");
            ActionButton no = Objects.requireNonNull(toButton(confirm.noAction()), "noAction requires a command");
            return new ConfirmationDialog(base, yes, no);
        }
        MultiActionScreen multi = (MultiActionScreen) screen;
        List<ActionButton> buttons = multi.actions().stream()
                .map(SpigotPoiDialogBackend::toButton)
                .filter(Objects::nonNull)
                .toList();
        ActionButton exit = multi.exitAction() != null ? toButton(multi.exitAction()) : null;
        return new MultiActionDialog(base, buttons, Math.max(1, multi.columns()), exit);
    }

    private static DialogInput toDialogInput(InputField field) {
        if (field instanceof TextField textField) {
            TextInput input = new TextInput(textField.key(), text(textField.label()))
                    .width(textField.width())
                    .labelVisible(true);
            if (!textField.initial().isEmpty()) {
                input.initial(textField.initial());
            }
            if (textField.maxLength() > 0) {
                input.maxLength(textField.maxLength());
            }
            return input;
        }
        OptionField optionField = (OptionField) field;
        List<InputOption> options = new ArrayList<>(optionField.options().size());
        for (OptionChoice choice : optionField.options()) {
            options.add(new InputOption(choice.id(), text(choice.display()), choice.selected()));
        }
        return new SingleOptionInput(optionField.key(), optionField.width(), text(optionField.label()), true, options);
    }

    private static @Nullable ActionButton toButton(ButtonSpec spec) {
        if (spec.commandTemplate() == null || spec.commandTemplate().isBlank()) {
            return null;
        }
        Action action = spec.isTemplate()
                ? new RunCommandAction(spec.commandTemplate())
                : new StaticAction(new ClickEvent(ClickEvent.Action.RUN_COMMAND,
                spec.commandTemplate().startsWith("/") ? spec.commandTemplate() : "/" + spec.commandTemplate()));
        BaseComponent tooltip = spec.tooltip() != null && !spec.tooltip().isBlank() ? text(spec.tooltip()) : null;
        return new ActionButton(text(spec.label()), tooltip, spec.width() > 0 ? spec.width() : null, action);
    }

    private static BaseComponent text(String miniMessage) {
        return TextComponent.fromLegacy(PoiDialogSpec.toLegacy(miniMessage));
    }
}
