package org.misqzy.controlmap.source.towny.model;

import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import lombok.experimental.UtilityClass;
import org.jspecify.annotations.Nullable;

/**
 * Extracts and normalizes Towny {@code TownLevel} names/numbers to match configured per-size icons.
 */
@UtilityClass
public final class TownLevelMatcher {
    private static final Pattern COLOR_CODES = Pattern.compile(
            "(?i)(?:&#[0-9a-f]{6}|\\{#[0-9a-f]{6}}|<#[0-9a-f]{6}>|[§&][0-9a-fk-orx])");
    private static final Pattern SLUG_SEPARATOR = Pattern.compile("[\\s_]+");

    /**
     * Derives a clean town size/type label from Towny's configured {@code TownLevel} postfix and prefix.
     * For example, {@code " (Large Town)"} becomes {@code "Large Town"}.
     */
    public static String extractTownType(@Nullable String namePostfix, @Nullable String namePrefix) {
        String postfix = cleanLabel(namePostfix);
        if (!postfix.isEmpty()) {
            return postfix;
        }
        return cleanLabel(namePrefix);
    }

    public static String normalizeKey(String key) {
        String cleaned = cleanLabel(key).toLowerCase(Locale.ROOT);
        return SLUG_SEPARATOR.matcher(cleaned).replaceAll("-");
    }

    public static <T> @Nullable Match<T> findMatch(int levelNumber, @Nullable String townType, Map<String, T> configured) {
        if (configured.isEmpty()) {
            return null;
        }
        if (townType != null && !townType.isBlank()) {
            String lower = townType.strip().toLowerCase(Locale.ROOT);
            T exact = configured.get(lower);
            if (exact != null) {
                return new Match<>(normalizeKey(lower), exact);
            }
            String slug = normalizeKey(townType);
            T bySlug = configured.get(slug);
            if (bySlug != null) {
                return new Match<>(slug, bySlug);
            }
        }
        if (levelNumber >= 0) {
            String numeric = Integer.toString(levelNumber);
            T byNumber = configured.get(numeric);
            if (byNumber != null) {
                return new Match<>(numeric, byNumber);
            }
            String prefixed = "level-" + numeric;
            T byPrefixed = configured.get(prefixed);
            if (byPrefixed != null) {
                return new Match<>(prefixed, byPrefixed);
            }
        }
        return null;
    }

    private static String cleanLabel(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String text = COLOR_CODES.matcher(raw).replaceAll("").strip();
        while (text.length() >= 2 && ((text.startsWith("(") && text.endsWith(")"))
                || (text.startsWith("[") && text.endsWith("]"))
                || (text.startsWith("{") && text.endsWith("}")))) {
            text = text.substring(1, text.length() - 1).strip();
        }
        return text;
    }

    public record Match<T>(String key, T value) {}
}
