package org.misqzy.controlmap.core.util;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;

/**
 * Renders popup and label templates with HTML escaping, conditional sections
 * ({@code {{#key}}...{{/key}}}), automatic omission of empty {@code <br>} lines,
 * and optional multi-locale {@code <template>} envelopes for web clients that switch locales live.
 */
@RequiredArgsConstructor
public final class PopupTemplateRenderer {
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{([a-z0-9-]+)}");
    private static final Pattern CONDITIONAL = Pattern.compile("\\{\\{#([a-z0-9-]+)}}(.*?)\\{\\{/\\1}}", Pattern.DOTALL);
    private static final Pattern BR_SPLIT = Pattern.compile("(?i)<br\\s*/?>");

    private final Map<String, Map<String, String>> translatedValueMaps;
    private final String translatedFieldKey;

    public PopupTemplateRenderer() {
        this(Map.of(), "");
    }

    public PopupTemplateRenderer(Map<String, Map<String, String>> plotTypeTranslations) {
        this(plotTypeTranslations, "type");
    }

    public String expand(String template, Map<String, String> values, boolean html) {
        String resolved = resolveConditionals(template, values);
        if (!html) {
            return replacePlaceholders(resolved, values, false, null);
        }
        String[] segments = BR_SPLIT.split(resolved, -1);
        var kept = new ArrayList<String>(segments.length);
        for (String segment : segments) {
            boolean[] state = new boolean[2]; // [0] = hadPlaceholder, [1] = hadNonEmptyValue
            String expanded = replacePlaceholders(segment, values, true, state);
            if (!state[0] || state[1]) {
                kept.add(expanded);
            }
        }
        return String.join("<br>", kept);
    }

    public String multiLocaleDetail(String template, Map<String, String> translations,
                                    Map<String, String> values, String rawFieldValue) {
        return multiLocaleDetail(template, translations, "", Map.of(), "", values, rawFieldValue);
    }

    public String multiLocaleDetail(String template, Map<String, String> translations, String defaultLabelTemplate,
                                    Map<String, String> labelTranslations, String fallbackLabel,
                                    Map<String, String> values, String rawFieldValue) {
        Set<String> extra = (!rawFieldValue.isEmpty() && !translatedFieldKey.isEmpty())
                ? translatedValueMaps.keySet()
                : Set.of();
        return multiLocaleDetail(template, translations, defaultLabelTemplate, labelTranslations,
                fallbackLabel, values, extra, locale -> localizedValues(values, rawFieldValue, locale));
    }

    public String multiLocaleDetail(String template, Map<String, String> translations, String defaultLabelTemplate,
                                    Map<String, String> labelTranslations, String fallbackLabel,
                                    Map<String, String> defaultValues, Set<String> extraLocales,
                                    Function<String, Map<String, String>> valuesByLocale) {
        String fallback = expand(template, defaultValues, true);
        var locales = new TreeSet<>(translations.keySet());
        locales.addAll(labelTranslations.keySet());
        locales.addAll(extraLocales);
        if (locales.isEmpty()) {
            return fallback;
        }
        var variants = new StringBuilder();
        boolean hasTranslation = false;
        boolean hasLabelTranslation = false;
        for (String locale : locales) {
            Map<String, String> localized = valuesByLocale.apply(locale);
            String popupTemplate = translations.getOrDefault(locale, template);
            String html = expand(popupTemplate, localized, true);
            String labelTemplate = labelTranslations.getOrDefault(locale, defaultLabelTemplate);
            String localizedLabel = labelTemplate.isEmpty() ? "" : expand(labelTemplate, localized, false);
            boolean labelDiffers = !localizedLabel.isEmpty() && !localizedLabel.equals(fallbackLabel);
            variants.append("<template data-cm-locale=\"").append(escapeHtml(locale)).append('\"');
            if (labelDiffers) {
                variants.append(" data-cm-label=\"").append(escapeHtml(localizedLabel)).append('\"');
                hasLabelTranslation = true;
            }
            if (html.equals(fallback)) {
                variants.append(" data-cm-fallback>");
            } else {
                variants.append('>').append(html);
                hasTranslation = true;
            }
            variants.append("</template>");
        }
        if (!hasTranslation && !hasLabelTranslation) {
            return fallback;
        }
        String defaultAttrs = !fallbackLabel.isEmpty()
                ? " data-cm-default data-cm-label=\"" + escapeHtml(fallbackLabel) + "\""
                : " data-cm-default";
        return "<div class=\"control-map-popup\"><div" + defaultAttrs + ">" + fallback
                + "</div><div data-cm-translated hidden></div>" + variants + "</div>";
    }

    private Map<String, String> localizedValues(Map<String, String> values, String rawValue, String locale) {
        if (rawValue.isEmpty() || translatedFieldKey.isEmpty()) {
            return values;
        }
        Map<String, String> byKey = translatedValueMaps.getOrDefault(locale, Map.of());
        String translated = byKey.get(rawValue);
        if (translated == null) {
            translated = byKey.get(rawValue.toLowerCase(Locale.ROOT));
        }
        if (translated == null || translated.equals(values.get(translatedFieldKey))) {
            return values;
        }
        var copy = new HashMap<>(values);
        copy.put(translatedFieldKey, translated);
        return copy;
    }

    private static String resolveConditionals(String template, Map<String, String> values) {
        String current = template;
        for (int depth = 0; depth < 4 && current.contains("{{#"); depth++) {
            String next = CONDITIONAL.matcher(current).replaceAll(match -> {
                String value = values.get(match.group(1));
                boolean truthy = value != null && !value.isEmpty() && !value.equals("0") && !value.equals("false");
                return Matcher.quoteReplacement(truthy ? match.group(2) : "");
            });
            if (next.equals(current)) {
                break;
            }
            current = next;
        }
        return current;
    }

    private static String replacePlaceholders(String template, Map<String, String> values, boolean html,
                                              boolean @Nullable [] state) {
        return PLACEHOLDER.matcher(template).replaceAll(match -> {
            String key = match.group(1);
            String value = values.get(key);
            if (value == null) {
                return Matcher.quoteReplacement(match.group());
            }
            if (state != null) {
                state[0] = true;
                if (!value.isEmpty()) {
                    state[1] = true;
                }
            }
            return Matcher.quoteReplacement(html ? escapeHtml(value) : value);
        });
    }

    public static String formatPrice(double price) {
        if (!Double.isFinite(price) || price < 0.0) {
            return "";
        }
        long rounded = Math.round(price);
        if (Math.abs(price - rounded) < 1e-6) {
            return Long.toString(rounded);
        }
        return String.format(Locale.ROOT, "%.2f", price);
    }

    public static String escapeHtml(String value) {
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }
}
