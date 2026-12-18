package org.misqzy.controlmap.core.util;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;

/**
 * Compiles simple glob wildcards ({@code *} and {@code ?}) into case-insensitive {@link Pattern}s.
 */
public final class WildcardMatcher {
    private WildcardMatcher() {}

    public static List<Pattern> compile(@Nullable List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        List<Pattern> result = new ArrayList<>(raw.size());
        for (String item : raw) {
            if (item == null || item.isBlank()) {
                continue;
            }
            StringBuilder regex = new StringBuilder("^");
            String trimmed = item.strip();
            boolean prevStar = false;
            for (int i = 0; i < trimmed.length(); i++) {
                char c = trimmed.charAt(i);
                if (c == '*') {
                    if (!prevStar) {
                        regex.append(".*");
                        prevStar = true;
                    }
                } else {
                    prevStar = false;
                    if (c == '?') {
                        regex.append('.');
                    } else {
                        regex.append(Pattern.quote(String.valueOf(c)));
                    }
                }
            }
            regex.append('$');
            result.add(Pattern.compile(regex.toString(), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE));
        }
        return List.copyOf(result);
    }

    public static boolean matchesAny(List<Pattern> patterns, @Nullable String text) {
        if (text == null || patterns.isEmpty()) {
            return false;
        }
        for (Pattern pattern : patterns) {
            if (pattern.matcher(text).matches()) {
                return true;
            }
        }
        return false;
    }
}
