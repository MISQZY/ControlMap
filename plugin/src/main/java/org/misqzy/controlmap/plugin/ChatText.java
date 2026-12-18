package org.misqzy.controlmap.plugin;

import java.util.regex.Pattern;

import lombok.experimental.UtilityClass;

@UtilityClass
final class ChatText {
    private static final Pattern FCOLOR = Pattern.compile("(?<!\\\\)</?fcolor:[0-9]+>", Pattern.CASE_INSENSITIVE);
    private static final Pattern EMPHASIS = Pattern.compile(
            "ControlMap|/(?:controlmap|cm) (?:reload|rescan|status|modules|debug|backup)|/poi(?: [a-z]+)?");

    static String withPulsePalette(String message) {
        return FCOLOR.matcher(message).find() ? message
                : "<fcolor:1>" + EMPHASIS.matcher(message).replaceAll("<fcolor:2>$0<fcolor:1>");
    }

    static String plain(String message) {
        return FCOLOR.matcher(message).replaceAll("").replace("\\<", "<");
    }
}
