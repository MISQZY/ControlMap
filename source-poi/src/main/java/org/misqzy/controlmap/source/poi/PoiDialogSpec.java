package org.misqzy.controlmap.source.poi;

import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.regex.Pattern;

import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.jspecify.annotations.Nullable;

/**
 * Platform-agnostic declarative specification for Minecraft 1.21.6+ native Dialog screens,
 * rendered by Paper / Folia's Dialog API or gracefully falling back to text commands.
 * <p>
 * Text strings support Adventure MiniMessage tags (e.g. {@code <gold>}, {@code <bold>}, {@code <gray>}).
 */
final class PoiDialogSpec {
    static final int DEFAULT_BODY_WIDTH = 320;

    private PoiDialogSpec() {}

    enum AfterAction {
        CLOSE,
        NONE,
        WAIT_FOR_RESPONSE
    }

    sealed interface BodyElement permits PlainBody, ItemBody {}

    record PlainBody(String text, int width) implements BodyElement {
        PlainBody(String text) {
            this(text, DEFAULT_BODY_WIDTH);
        }
    }

    record ItemBody(Material material, @Nullable String description, int descriptionWidth) implements BodyElement {
        ItemBody(Material material, @Nullable String description) {
            this(material, description, 280);
        }
    }

    sealed interface InputField permits TextField, OptionField {
        String key();

        String label();

        int width();
    }

    record TextField(
            String key,
            String label,
            String initial,
            int maxLength,
            int width,
            int maxLines,
            int multilineHeight
    ) implements InputField {
        TextField(String key, String label, String initial, int maxLength, int width) {
            this(key, label, initial, maxLength, width, 1, 0);
        }

        boolean isMultiline() {
            return maxLines > 1;
        }
    }

    record OptionChoice(String id, String display, boolean selected) {}

    record OptionField(String key, String label, List<OptionChoice> options, int width) implements InputField {}

    record ButtonSpec(
            String label,
            @Nullable String tooltip,
            int width,
            @Nullable String commandTemplate,
            boolean isTemplate,
            @Nullable BiConsumer<Player, Map<String, String>> callback
    ) {
        static ButtonSpec command(String label, @Nullable String tooltip, int width,
                                  String command, @Nullable BiConsumer<Player, Map<String, String>> callback) {
            return new ButtonSpec(label, tooltip, width, command, false, callback);
        }

        static ButtonSpec template(String label, @Nullable String tooltip, int width,
                                   String template, @Nullable BiConsumer<Player, Map<String, String>> callback) {
            return new ButtonSpec(label, tooltip, width, template, true, callback);
        }
    }

    sealed interface Screen permits MultiActionScreen, ConfirmScreen {
        String title();

        List<BodyElement> body();

        List<InputField> inputs();

        AfterAction afterAction();
    }

    record MultiActionScreen(
            String title,
            List<BodyElement> body,
            List<InputField> inputs,
            List<ButtonSpec> actions,
            int columns,
            @Nullable ButtonSpec exitAction,
            AfterAction afterAction
    ) implements Screen {
        MultiActionScreen(String title, List<BodyElement> body, List<InputField> inputs,
                          List<ButtonSpec> actions, int columns, @Nullable ButtonSpec exitAction) {
            this(title, body, inputs, actions, columns, exitAction, AfterAction.CLOSE);
        }
    }

    record ConfirmScreen(
            String title,
            List<BodyElement> body,
            List<InputField> inputs,
            ButtonSpec yesAction,
            ButtonSpec noAction,
            AfterAction afterAction
    ) implements Screen {
        ConfirmScreen(String title, List<BodyElement> body, List<InputField> inputs,
                      ButtonSpec yesAction, ButtonSpec noAction) {
            this(title, body, inputs, yesAction, noAction, AfterAction.CLOSE);
        }
    }

    interface Backend {
        String name();

        boolean isSupported(Player player);

        boolean show(Player player, Screen screen);
    }

    private static final Pattern MINI_TAG_NAME = Pattern.compile("[a-z_]+");

    /**
     * Escapes literal user-entered text so MiniMessage tags inside marker names or descriptions
     * are rendered literally instead of being parsed as formatting.
     */
    static String escapeMiniMessage(@Nullable String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        return raw.replace("\\", "\\\\").replace("<", "\\<");
    }

    static String stripTags(@Nullable String miniMessage) {
        return parseMiniMessage(miniMessage, false);
    }

    static String toLegacy(@Nullable String miniMessage) {
        return parseMiniMessage(miniMessage, true);
    }

    private static String parseMiniMessage(@Nullable String miniMessage, boolean legacyCodes) {
        if (miniMessage == null || miniMessage.isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder(miniMessage.length());
        int len = miniMessage.length();
        for (int i = 0; i < len; i++) {
            char c = miniMessage.charAt(i);
            if (c == '\\' && i + 1 < len) {
                char next = miniMessage.charAt(i + 1);
                if (next == '\\' || next == '<') {
                    out.append(next);
                    i++;
                    continue;
                }
            }
            if (c == '<') {
                int close = miniMessage.indexOf('>', i + 1);
                if (close > i + 1) {
                    boolean closing = miniMessage.charAt(i + 1) == '/';
                    String tag = miniMessage.substring(closing ? i + 2 : i + 1, close);
                    if (MINI_TAG_NAME.matcher(tag).matches()) {
                        if (legacyCodes) {
                            out.append(closing ? "§r" : legacyCodeFor(tag));
                        }
                        i = close;
                        continue;
                    }
                }
            }
            out.append(c);
        }
        return out.toString();
    }

    private static String legacyCodeFor(String tag) {
        return switch (tag) {
            case "black" -> "§0";
            case "dark_blue" -> "§1";
            case "dark_green" -> "§2";
            case "dark_aqua" -> "§3";
            case "dark_red" -> "§4";
            case "dark_purple" -> "§5";
            case "gold" -> "§6";
            case "gray" -> "§7";
            case "dark_gray" -> "§8";
            case "blue" -> "§9";
            case "green" -> "§a";
            case "aqua" -> "§b";
            case "red" -> "§c";
            case "light_purple" -> "§d";
            case "yellow" -> "§e";
            case "white" -> "§f";
            case "bold", "b" -> "§l";
            case "italic", "i" -> "§o";
            case "underlined", "u" -> "§n";
            case "strikethrough", "st" -> "§m";
            case "reset" -> "§r";
            default -> "";
        };
    }
}
