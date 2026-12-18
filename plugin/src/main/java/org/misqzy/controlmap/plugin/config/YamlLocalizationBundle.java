package org.misqzy.controlmap.plugin.config;

import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.module.LocalizationBundle;

/**
 * YAML-backed {@link LocalizationBundle} providing the active server locale and all installed locale overrides.
 */
public final class YamlLocalizationBundle implements LocalizationBundle {
    private final String activeLocale;
    private final YamlConfiguration activeMessages;
    private final Map<String, YamlConfiguration> allLocales;

    public YamlLocalizationBundle(String activeLocale, YamlConfiguration activeMessages,
                                  Map<String, YamlConfiguration> allLocales) {
        this.activeLocale = activeLocale;
        this.activeMessages = activeMessages;
        this.allLocales = Map.copyOf(allLocales);
    }

    @Override
    public String activeLocale() {
        return activeLocale;
    }

    @Override
    public Set<String> availableLocales() {
        return Collections.unmodifiableSet(new TreeSet<>(allLocales.keySet()));
    }

    @Override
    public Optional<String> findText(String key) {
        if (activeMessages.get(key) instanceof String value && !value.isBlank()) {
            return Optional.of(value);
        }
        return Optional.empty();
    }

    @Override
    public String text(String key, String fallback) {
        return findText(key).orElse(fallback);
    }

    @Override
    public Map<String, String> translations(String key) {
        Map<String, String> result = new TreeMap<>();
        allLocales.forEach((locale, config) -> {
            if (config.get(key) instanceof String value && !value.isBlank()) {
                result.put(locale, value);
            }
        });
        return Collections.unmodifiableSortedMap(new TreeMap<>(result));
    }

    @Override
    public Map<String, String> section(String path) {
        return readSectionEntries(activeMessages.getConfigurationSection(path));
    }

    @Override
    public Map<String, Map<String, String>> sectionTranslations(String path) {
        Map<String, Map<String, String>> byLocale = new HashMap<>();
        allLocales.forEach((locale, config) -> {
            var entries = readSectionEntries(config.getConfigurationSection(path));
            if (!entries.isEmpty()) {
                byLocale.put(locale, entries);
            }
        });
        return Map.copyOf(byLocale);
    }

    private static Map<String, String> readSectionEntries(@Nullable ConfigurationSection section) {
        if (section == null) {
            return Map.of();
        }
        Map<String, String> entries = new HashMap<>();
        for (String key : section.getKeys(false)) {
            if (section.get(key) instanceof String value && !value.isBlank()) {
                entries.put(key.toLowerCase(Locale.ROOT), value);
            }
        }
        return Map.copyOf(entries);
    }
}
