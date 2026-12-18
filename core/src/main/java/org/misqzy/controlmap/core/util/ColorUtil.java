package org.misqzy.controlmap.core.util;

import java.util.Locale;
import java.util.OptionalDouble;
import java.util.regex.Pattern;

import lombok.experimental.UtilityClass;
import org.jspecify.annotations.Nullable;

@UtilityClass
public final class ColorUtil {
    private static final Pattern HEX_WITH_HASH = Pattern.compile("#[0-9a-fA-F]{6}([0-9a-fA-F]{2})?");
    private static final Pattern HEX_BODY = Pattern.compile("[0-9a-fA-F]{6}([0-9a-fA-F]{2})?");

    public static OptionalDouble embeddedOpacity(@Nullable Object value) {
        if (!(value instanceof String raw)) {
            return OptionalDouble.empty();
        }
        String text = raw.strip();
        if (!HEX_WITH_HASH.matcher(text).matches()) {
            return OptionalDouble.empty();
        }
        return OptionalDouble.of(text.length() == 9 ? Integer.parseInt(text.substring(7), 16) / 255.0 : 1.0);
    }

    public static int parseHexRgb(@Nullable String raw, int fallback) {
        if (raw == null) {
            return fallback;
        }
        String trimmed = raw.strip();
        if (trimmed.startsWith("#")) {
            trimmed = trimmed.substring(1);
        }
        if (HEX_BODY.matcher(trimmed).matches()) {
            return Integer.parseInt(trimmed.substring(0, 6), 16);
        }
        return fallback;
    }

    public static @Nullable Integer ownerColor(@Nullable String owner) {
        if (owner == null || owner.isEmpty()) {
            return null;
        }
        int hash = owner.toLowerCase(Locale.ROOT).hashCode();
        hash ^= (hash >>> 16);
        hash *= 0x45d9f3b;
        hash ^= (hash >>> 16);
        float hue = ((hash & 0x7fffffff) % 360) / 60.0f;
        float saturation = 0.65f;
        float value = 0.85f;
        float chroma = value * saturation;
        float x = chroma * (1.0f - Math.abs((hue % 2.0f) - 1.0f));
        float m = value - chroma;
        float r, g, b;
        if (hue < 1.0f) {
            r = chroma; g = x; b = 0;
        } else if (hue < 2.0f) {
            r = x; g = chroma; b = 0;
        } else if (hue < 3.0f) {
            r = 0; g = chroma; b = x;
        } else if (hue < 4.0f) {
            r = 0; g = x; b = chroma;
        } else if (hue < 5.0f) {
            r = x; g = 0; b = chroma;
        } else {
            r = chroma; g = 0; b = x;
        }
        int red = Math.round((r + m) * 255.0f);
        int green = Math.round((g + m) * 255.0f);
        int blue = Math.round((b + m) * 255.0f);
        return (red << 16) | (green << 8) | blue;
    }

    public static int argb(int rgb, float opacity) {
        int alpha = Math.clamp(Math.round(opacity * 255.0f), 0, 255);
        return (alpha << 24) | (rgb & 0x00FFFFFF);
    }
}
