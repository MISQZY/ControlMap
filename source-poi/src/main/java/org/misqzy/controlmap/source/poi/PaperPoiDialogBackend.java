package org.misqzy.controlmap.source.poi;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.source.poi.PoiDialogSpec.AfterAction;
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
 * Reflective bridge for Paper / Purpur / Folia 1.21.6+ native Dialog API
 * ({@code io.papermc.paper.dialog.Dialog}) with Adventure MiniMessage styling,
 * item headers, wide body layout, multiline inputs, and callback or proxy-safe command actions.
 */
final class PaperPoiDialogBackend implements PoiDialogSpec.Backend {
    private static final int MIN_DIALOG_PROTOCOL_VERSION = 771; // Minecraft 1.21.6
    private static final int MAX_COMMAND_INPUT_LENGTH = 200;

    private final Logger logger;
    private final BooleanSupplier preferCommandActions;
    private volatile boolean initialized;
    private volatile boolean available;

    private @Nullable Method showDialogMethod;
    private @Nullable Method getProtocolVersionMethod;
    private @Nullable Class<?> componentClassRef;
    private @Nullable Class<?> actionButtonClassRef;
    private @Nullable Class<?> dialogActionClassRef;
    private @Nullable Method registryFactoryEmptyMethod;
    private @Nullable Method entryBaseMethod;
    private @Nullable Method entryTypeMethod;
    private @Nullable Method componentTextMethod;
    private @Nullable Object miniMessageInstance;
    private @Nullable Method miniMessageDeserializeMethod;
    private @Nullable Method dialogCreateMethod;
    private @Nullable Method dialogBaseBuilderMethod;
    private @Nullable Method dialogBodyPlainMethod;
    private @Nullable Method dialogBodyPlainWidthMethod;
    private @Nullable Method dialogBodyItemMethod;
    private @Nullable Class<?> afterActionEnumClass;
    private @Nullable Method dialogInputTextMethod;
    private @Nullable Method multilineOptionsCreateMethod;
    private @Nullable Class<?> multilineOptionsClass;
    private @Nullable Method dialogInputSingleOptionMethod;
    private @Nullable Method optionEntryCreateMethod;
    private @Nullable Method actionButtonBuilderMethod;
    private @Nullable Method dialogActionCustomClickMethod;
    private @Nullable Method dialogActionCommandTemplateMethod;
    private @Nullable Method dialogActionStaticActionMethod;
    private @Nullable Method clickEventRunCommandMethod;
    private @Nullable Method dialogTypeMultiActionMethod;
    private @Nullable Method dialogTypeConfirmationMethod;
    private @Nullable Class<?> dialogActionCallbackClass;
    private @Nullable Method responseGetTextMethod;
    private @Nullable Object defaultClickOptions;

    PaperPoiDialogBackend(Logger logger) {
        this(logger, () -> false);
    }

    PaperPoiDialogBackend(Logger logger, BooleanSupplier preferCommandActions) {
        this.logger = logger;
        this.preferCommandActions = preferCommandActions;
    }

    @Override
    public String name() {
        return "paper-dialog";
    }

    @Override
    public boolean isSupported(Player player) {
        ensureInitialized();
        if (!available) {
            return false;
        }
        if (getProtocolVersionMethod != null) {
            try {
                Object result = getProtocolVersionMethod.invoke(player);
                if (result instanceof Integer protocol && protocol > 0 && protocol < MIN_DIALOG_PROTOCOL_VERSION) {
                    return false;
                }
            } catch (ReflectiveOperationException | RuntimeException ignored) {
            }
        }
        return true;
    }

    @Override
    public boolean show(Player player, Screen screen) {
        ensureInitialized();
        if (!available || showDialogMethod == null || dialogCreateMethod == null
                || registryFactoryEmptyMethod == null || entryBaseMethod == null || entryTypeMethod == null) {
            return false;
        }
        try {
            Object dialogBase = buildDialogBase(screen);
            Object dialogType = buildDialogType(screen);
            Method emptyMethod = registryFactoryEmptyMethod;
            Method baseMethod = entryBaseMethod;
            Method typeMethod = entryTypeMethod;
            Consumer<Object> factoryConsumer = registryFactory -> {
                try {
                    Object entryBuilder = emptyMethod.invoke(registryFactory);
                    baseMethod.invoke(entryBuilder, dialogBase);
                    typeMethod.invoke(entryBuilder, dialogType);
                } catch (ReflectiveOperationException exception) {
                    throw new IllegalStateException("Could not populate Paper DialogRegistryEntry", exception);
                }
            };
            Object dialog = dialogCreateMethod.invoke(null, factoryConsumer);
            showDialogMethod.invoke(player, dialog);
            return true;
        } catch (Throwable failure) {
            logger.log(Level.WARNING, "Paper Dialog API invocation failed; falling back", failure);
            return false;
        }
    }

    private void ensureInitialized() {
        if (initialized) {
            return;
        }
        synchronized (this) {
            if (initialized) {
                return;
            }
            try {
                Class<?> componentClass = Class.forName("net.kyori.adventure.text.Component");
                Class<?> dialogLikeClass = Class.forName("net.kyori.adventure.dialog.DialogLike");
                Class<?> dialogClass = Class.forName("io.papermc.paper.dialog.Dialog");
                Class<?> dialogBaseClass = Class.forName("io.papermc.paper.registry.data.dialog.DialogBase");
                Class<?> dialogBodyClass = Class.forName("io.papermc.paper.registry.data.dialog.body.DialogBody");
                Class<?> plainBodyClass = Class.forName(
                        "io.papermc.paper.registry.data.dialog.body.PlainMessageDialogBody");
                Class<?> dialogInputClass = Class.forName("io.papermc.paper.registry.data.dialog.input.DialogInput");
                Class<?> optionEntryClass = Class.forName(
                        "io.papermc.paper.registry.data.dialog.input.SingleOptionDialogInput$OptionEntry");
                Class<?> actionButtonClass = Class.forName("io.papermc.paper.registry.data.dialog.ActionButton");
                Class<?> dialogActionClass = Class.forName("io.papermc.paper.registry.data.dialog.action.DialogAction");
                Class<?> dialogTypeClass = Class.forName("io.papermc.paper.registry.data.dialog.type.DialogType");
                Class<?> callbackClass = Class.forName(
                        "io.papermc.paper.registry.data.dialog.action.DialogActionCallback");
                Class<?> responseClass = Class.forName("io.papermc.paper.dialog.DialogResponseView");
                Class<?> clickOptionsClass = Class.forName("net.kyori.adventure.text.event.ClickCallback$Options");
                Class<?> clickEventClass = Class.forName("net.kyori.adventure.text.event.ClickEvent");
                Class<?> registryFactoryClass = Class.forName("io.papermc.paper.registry.RegistryBuilderFactory");
                Class<?> entryBuilderClass = Class.forName(
                        "io.papermc.paper.registry.data.dialog.DialogRegistryEntry$Builder");

                this.componentClassRef = componentClass;
                this.actionButtonClassRef = actionButtonClass;
                this.dialogActionClassRef = dialogActionClass;
                this.registryFactoryEmptyMethod = registryFactoryClass.getMethod("empty");
                this.entryBaseMethod = entryBuilderClass.getMethod("base", dialogBaseClass);
                this.entryTypeMethod = entryBuilderClass.getMethod("type", dialogTypeClass);

                this.showDialogMethod = Player.class.getMethod("showDialog", dialogLikeClass);
                this.getProtocolVersionMethod = optionalMethod(Player.class, "getProtocolVersion");
                this.componentTextMethod = componentClass.getMethod("text", String.class);
                initMiniMessage();

                this.dialogCreateMethod = dialogClass.getMethod("create", Consumer.class);
                this.dialogBaseBuilderMethod = dialogBaseClass.getMethod("builder", componentClass);
                this.dialogBodyPlainMethod = dialogBodyClass.getMethod("plainMessage", componentClass);
                this.dialogBodyPlainWidthMethod = optionalMethod(dialogBodyClass, "plainMessage", componentClass, int.class);
                this.dialogBodyItemMethod = optionalMethod(dialogBodyClass, "item",
                        ItemStack.class, plainBodyClass, boolean.class, boolean.class, int.class, int.class);
                this.afterActionEnumClass = optionalClass(
                        "io.papermc.paper.registry.data.dialog.DialogBase$DialogAfterAction");

                this.dialogInputTextMethod = dialogInputClass.getMethod("text", String.class, componentClass);
                this.multilineOptionsClass = optionalClass(
                        "io.papermc.paper.registry.data.dialog.input.TextDialogInput$MultilineOptions");
                if (this.multilineOptionsClass != null) {
                    this.multilineOptionsCreateMethod = optionalMethod(
                            this.multilineOptionsClass, "create", Integer.class, Integer.class);
                }

                this.dialogInputSingleOptionMethod = dialogInputClass.getMethod(
                        "singleOption", String.class, componentClass, List.class);
                this.optionEntryCreateMethod = optionEntryClass.getMethod(
                        "create", String.class, componentClass, boolean.class);
                this.actionButtonBuilderMethod = actionButtonClass.getMethod("builder", componentClass);
                this.dialogActionCallbackClass = callbackClass;
                this.responseGetTextMethod = responseClass.getMethod("getText", String.class);
                this.dialogActionCustomClickMethod = dialogActionClass.getMethod(
                        "customClick", callbackClass, clickOptionsClass);
                this.dialogActionCommandTemplateMethod = optionalMethod(dialogActionClass, "commandTemplate", String.class);
                this.dialogActionStaticActionMethod = optionalMethod(dialogActionClass, "staticAction", clickEventClass);
                this.clickEventRunCommandMethod = optionalMethod(clickEventClass, "runCommand", String.class);
                this.dialogTypeMultiActionMethod = dialogTypeClass.getMethod("multiAction", List.class);
                this.dialogTypeConfirmationMethod = dialogTypeClass.getMethod(
                        "confirmation", actionButtonClass, actionButtonClass);

                Method optionsBuilderMethod = clickOptionsClass.getMethod("builder");
                Object optionsBuilder = optionsBuilderMethod.invoke(null);
                Class<?> optionsBuilderType = optionsBuilderMethod.getReturnType();
                Method lifetimeMethod = optionalMethod(optionsBuilderType, "lifetime", Duration.class);
                if (lifetimeMethod != null) {
                    lifetimeMethod.invoke(optionsBuilder, Duration.ofMinutes(10));
                }
                Method usesMethod = optionalMethod(optionsBuilderType, "uses", int.class);
                if (usesMethod != null) {
                    usesMethod.invoke(optionsBuilder, -1); // ClickCallback.UNLIMITED_USES
                }
                this.defaultClickOptions = optionsBuilderType.getMethod("build").invoke(optionsBuilder);

                this.available = true;
            } catch (ClassNotFoundException | NoSuchMethodException | LinkageError ignored) {
                this.available = false;
            } catch (ReflectiveOperationException exception) {
                logger.log(Level.FINE, "Could not initialize Paper Dialog bridge", exception);
                this.available = false;
            } finally {
                this.initialized = true;
            }
        }
    }

    private void initMiniMessage() {
        try {
            Class<?> mmClass = Class.forName("net.kyori.adventure.text.minimessage.MiniMessage");
            Object instance = mmClass.getMethod("miniMessage").invoke(null);
            Method deserialize = optionalMethod(mmClass, "deserialize", Object.class);
            if (deserialize == null) {
                deserialize = optionalMethod(mmClass, "deserialize", String.class);
            }
            if (deserialize != null) {
                this.miniMessageInstance = instance;
                this.miniMessageDeserializeMethod = deserialize;
            }
        } catch (Throwable ignored) {
            this.miniMessageInstance = null;
            this.miniMessageDeserializeMethod = null;
        }
    }

    private Object component(String text) throws ReflectiveOperationException {
        if (miniMessageInstance != null && miniMessageDeserializeMethod != null) {
            try {
                return miniMessageDeserializeMethod.invoke(miniMessageInstance, text);
            } catch (ReflectiveOperationException ignored) {
            }
        }
        return componentTextMethod.invoke(null, PoiDialogSpec.stripTags(text));
    }

    private Object buildDialogBase(Screen screen) throws ReflectiveOperationException {
        Object builder = dialogBaseBuilderMethod.invoke(null, component(screen.title()));
        Class<?> builderInterface = dialogBaseBuilderMethod.getReturnType();

        if (!screen.body().isEmpty()) {
            List<Object> bodies = new ArrayList<>(screen.body().size());
            for (BodyElement element : screen.body()) {
                bodies.add(buildBodyElement(element));
            }
            builderInterface.getMethod("body", List.class).invoke(builder, bodies);
        }

        if (!screen.inputs().isEmpty()) {
            List<Object> inputs = new ArrayList<>(screen.inputs().size());
            for (InputField field : screen.inputs()) {
                inputs.add(buildInput(field));
            }
            builderInterface.getMethod("inputs", List.class).invoke(builder, inputs);
        }

        builderInterface.getMethod("canCloseWithEscape", boolean.class).invoke(builder, true);
        builderInterface.getMethod("pause", boolean.class).invoke(builder, false);
        AfterAction effectiveAfter = preferCommandActions.getAsBoolean() ? AfterAction.CLOSE : screen.afterAction();
        applyAfterAction(builder, builderInterface, effectiveAfter);
        return builderInterface.getMethod("build").invoke(builder);
    }

    private void applyAfterAction(Object builder, Class<?> builderInterface, AfterAction afterAction) {
        if (afterActionEnumClass == null || !afterActionEnumClass.isEnum()) {
            return;
        }
        try {
            @SuppressWarnings({"unchecked", "rawtypes"})
            Object enumValue = Enum.valueOf((Class<? extends Enum>) afterActionEnumClass, afterAction.name());
            Method afterMethod = optionalMethod(builderInterface, "afterAction", afterActionEnumClass);
            if (afterMethod != null) {
                afterMethod.invoke(builder, enumValue);
            }
        } catch (Throwable ignored) {
        }
    }

    private Object buildBodyElement(BodyElement element) throws ReflectiveOperationException {
        if (element instanceof PlainBody plain) {
            return buildPlainBody(plain.text(), plain.width());
        }
        ItemBody item = (ItemBody) element;
        if (dialogBodyItemMethod != null) {
            Object description = item.description() != null && !item.description().isBlank()
                    ? buildPlainBody(item.description(), item.descriptionWidth())
                    : null;
            return dialogBodyItemMethod.invoke(null,
                    new ItemStack(item.material()), description, false, false, 16, 16);
        }
        return buildPlainBody(item.description() != null ? item.description() : "", item.descriptionWidth());
    }

    private Object buildPlainBody(String text, int width) throws ReflectiveOperationException {
        Object comp = component(text);
        if (dialogBodyPlainWidthMethod != null && width > 0) {
            return dialogBodyPlainWidthMethod.invoke(null, comp, Math.clamp(width, 1, 1024));
        }
        return dialogBodyPlainMethod.invoke(null, comp);
    }

    private Object buildInput(InputField field) throws ReflectiveOperationException {
        if (field instanceof TextField textField) {
            Object builder = dialogInputTextMethod.invoke(null, textField.key(), component(textField.label()));
            Class<?> builderType = dialogInputTextMethod.getReturnType();
            builderType.getMethod("width", int.class).invoke(builder, textField.width());
            builderType.getMethod("labelVisible", boolean.class).invoke(builder, true);
            boolean commandMode = preferCommandActions.getAsBoolean();
            String initial = commandMode
                    ? textField.initial().replace('\r', ' ').replace('\n', ' ')
                    : textField.initial();
            if (!initial.isEmpty()) {
                builderType.getMethod("initial", String.class).invoke(builder, initial);
            }
            if (textField.maxLength() > 0) {
                int effectiveMax = commandMode
                        ? Math.min(textField.maxLength(), MAX_COMMAND_INPUT_LENGTH)
                        : textField.maxLength();
                builderType.getMethod("maxLength", int.class).invoke(builder, effectiveMax);
            }
            // In command-action mode, disallow newlines so players cannot be kicked for illegal chat characters.
            if (textField.isMultiline() && !commandMode
                    && multilineOptionsClass != null && multilineOptionsCreateMethod != null) {
                Method multilineMethod = optionalMethod(builderType, "multiline", multilineOptionsClass);
                if (multilineMethod != null) {
                    Integer height = textField.multilineHeight() > 0 ? textField.multilineHeight() : null;
                    Object options = multilineOptionsCreateMethod.invoke(null, textField.maxLines(), height);
                    multilineMethod.invoke(builder, options);
                }
            }
            return builderType.getMethod("build").invoke(builder);
        }
        OptionField optionField = (OptionField) field;
        List<Object> entries = new ArrayList<>(optionField.options().size());
        for (OptionChoice choice : optionField.options()) {
            entries.add(optionEntryCreateMethod.invoke(null, choice.id(), component(choice.display()), choice.selected()));
        }
        Object builder = dialogInputSingleOptionMethod.invoke(
                null, optionField.key(), component(optionField.label()), entries);
        Class<?> builderType = dialogInputSingleOptionMethod.getReturnType();
        builderType.getMethod("width", int.class).invoke(builder, optionField.width());
        builderType.getMethod("labelVisible", boolean.class).invoke(builder, true);
        return builderType.getMethod("build").invoke(builder);
    }

    private Object buildDialogType(Screen screen) throws ReflectiveOperationException {
        List<String> inputKeys = screen.inputs().stream().map(InputField::key).toList();
        if (screen instanceof ConfirmScreen confirm) {
            Object yesBtn = buildActionButton(confirm.yesAction(), inputKeys);
            Object noBtn = buildActionButton(confirm.noAction(), inputKeys);
            return dialogTypeConfirmationMethod.invoke(null, yesBtn, noBtn);
        }
        MultiActionScreen multi = (MultiActionScreen) screen;
        List<Object> buttons = new ArrayList<>(multi.actions().size());
        for (ButtonSpec spec : multi.actions()) {
            buttons.add(buildActionButton(spec, inputKeys));
        }
        Object builder = dialogTypeMultiActionMethod.invoke(null, buttons);
        Class<?> builderType = dialogTypeMultiActionMethod.getReturnType();
        builderType.getMethod("columns", int.class).invoke(builder, Math.max(1, multi.columns()));
        if (multi.exitAction() != null && actionButtonClassRef != null) {
            builderType.getMethod("exitAction", actionButtonClassRef)
                    .invoke(builder, buildActionButton(multi.exitAction(), inputKeys));
        }
        return builderType.getMethod("build").invoke(builder);
    }

    private Object buildActionButton(ButtonSpec spec, List<String> inputKeys) throws ReflectiveOperationException {
        Object builder = actionButtonBuilderMethod.invoke(null, component(spec.label()));
        Class<?> builderType = actionButtonBuilderMethod.getReturnType();
        if (spec.tooltip() != null && !spec.tooltip().isBlank() && componentClassRef != null) {
            builderType.getMethod("tooltip", componentClassRef).invoke(builder, component(spec.tooltip()));
        }
        if (spec.width() > 0) {
            builderType.getMethod("width", int.class).invoke(builder, spec.width());
        }
        Object action = null;
        boolean useCommandMode = preferCommandActions.getAsBoolean();
        if (useCommandMode) {
            action = createCommandAction(spec);
        }
        if (action == null && spec.callback() != null) {
            action = createCustomClickAction(spec.callback(), inputKeys);
        }
        if (action == null) {
            action = createCommandAction(spec);
        }
        if (action != null && dialogActionClassRef != null) {
            builderType.getMethod("action", dialogActionClassRef).invoke(builder, action);
        }
        return builderType.getMethod("build").invoke(builder);
    }

    private @Nullable Object createCommandAction(ButtonSpec spec) throws ReflectiveOperationException {
        String command = spec.commandTemplate();
        if (command == null || command.isBlank()) {
            return null;
        }
        if (spec.isTemplate() && dialogActionCommandTemplateMethod != null) {
            String withoutSlash = command.startsWith("/") ? command.substring(1) : command;
            return dialogActionCommandTemplateMethod.invoke(null, withoutSlash);
        }
        if (dialogActionStaticActionMethod != null && clickEventRunCommandMethod != null) {
            String withSlash = command.startsWith("/") ? command : "/" + command;
            Object clickEvent = clickEventRunCommandMethod.invoke(null, withSlash);
            return dialogActionStaticActionMethod.invoke(null, clickEvent);
        }
        return null;
    }

    private Object createCustomClickAction(BiConsumer<Player, Map<String, String>> callback,
                                           List<String> inputKeys) throws ReflectiveOperationException {
        Object proxy = Proxy.newProxyInstance(
                dialogActionCallbackClass.getClassLoader(),
                new Class<?>[]{dialogActionCallbackClass},
                (p, method, args) -> {
                    if (method.getDeclaringClass() == Object.class) {
                        return switch (method.getName()) {
                            case "equals" -> args != null && args.length == 1 && p == args[0];
                            case "hashCode" -> System.identityHashCode(p);
                            case "toString" -> "ControlMapPoiDialogCallback";
                            default -> null;
                        };
                    }
                    if (method.getName().equals("accept") && args != null && args.length == 2) {
                        Player player = resolvePlayer(args[1]);
                        if (player != null) {
                            try {
                                Map<String, String> values = extractInputs(args[0], inputKeys);
                                callback.accept(player, values);
                            } catch (IllegalStateException staleReload) {
                                logger.log(Level.FINE, "Ignoring stale POI dialog callback after reload for " + player.getName());
                            } catch (RuntimeException exception) {
                                logger.log(Level.WARNING, "POI dialog callback failed for " + player.getName(), exception);
                            }
                        }
                    }
                    return null;
                }
        );
        return dialogActionCustomClickMethod.invoke(null, proxy, defaultClickOptions);
    }

    private static @Nullable Player resolvePlayer(@Nullable Object audience) {
        if (audience instanceof Player player) {
            return player;
        }
        if (audience == null) {
            return null;
        }
        try {
            Method audiencesMethod = audience.getClass().getMethod("audiences");
            Object nested = audiencesMethod.invoke(audience);
            if (nested instanceof Iterable<?> iterable) {
                for (Object item : iterable) {
                    Player found = resolvePlayer(item);
                    if (found != null) {
                        return found;
                    }
                }
            }
        } catch (ReflectiveOperationException ignored) {
        }
        return null;
    }

    private Map<String, String> extractInputs(@Nullable Object responseView, List<String> inputKeys) {
        if (responseView == null || responseGetTextMethod == null || inputKeys.isEmpty()) {
            return Map.of();
        }
        Map<String, String> values = new LinkedHashMap<>();
        for (String key : inputKeys) {
            try {
                Object val = responseGetTextMethod.invoke(responseView, key);
                if (val instanceof String text) {
                    values.put(key, text);
                }
            } catch (ReflectiveOperationException ignored) {
            }
        }
        return values;
    }

    private static @Nullable Method optionalMethod(Class<?> owner, String name, Class<?>... params) {
        try {
            return owner.getMethod(name, params);
        } catch (NoSuchMethodException ignored) {
            return null;
        }
    }

    private static @Nullable Class<?> optionalClass(String name) {
        try {
            return Class.forName(name);
        } catch (ClassNotFoundException ignored) {
            return null;
        }
    }
}
