package org.misqzy.controlmap.plugin.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;
import java.util.regex.Pattern;

import lombok.experimental.UtilityClass;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.config.BackupManager;
import org.misqzy.controlmap.core.config.ManagedYamlConfig;

@UtilityClass
final class CoreSettingsLoader {
    static final int GENERAL_VERSION = 1;
    static final int INTEGRATIONS_VERSION = 1;
    static final int LOCALIZATION_VERSION = 1;

    private static final String GENERAL_FILE = "config.yaml";
    private static final String INTEGRATIONS_FILE = "integrations.yaml";
    private static final String LOCALE_CODE = "[a-z]{2,3}(?:_[a-z0-9]{2,8})*";
    private static final Pattern LOCALE_FILE = Pattern.compile("messages_(" + LOCALE_CODE + ")\\.yaml");

    static CoreSettings load(Path directory, @Nullable BackupManager backupManager, @Nullable Logger logger)
            throws IOException, InvalidConfigurationException {
        Files.createDirectories(directory);

        var general = ManagedYamlConfig.builder(directory.resolve(GENERAL_FILE), CoreSettingsLoader.class, GENERAL_FILE)
                .currentVersion(GENERAL_VERSION)
                .syncMissingDefaults(true)
                .backupManager(backupManager)
                .logger(logger)
                .load()
                .config();

        boolean backupsEnabled = CoreYamlReader.bool(general, "backups.enabled");
        int maxBackups = CoreYamlReader.integer(general, "backups.max-count", 0);
        if (backupManager != null) {
            backupManager.configure(backupsEnabled, maxBackups);
        }

        var integrations = ManagedYamlConfig.builder(
                        directory.resolve(INTEGRATIONS_FILE), CoreSettingsLoader.class, INTEGRATIONS_FILE)
                .currentVersion(INTEGRATIONS_VERSION)
                .syncMissingDefaults(true)
                .backupManager(backupManager)
                .logger(logger)
                .load()
                .config();

        int refreshTicks = CoreYamlReader.integer(general, "refresh-ticks", 1);
        int fullRescanTicks = CoreYamlReader.integer(general, "full-rescan-ticks", 1);
        int entriesPerTick = CoreYamlReader.integer(general, "snapshot-entries-per-tick", 1);
        int budgetMillis = CoreYamlReader.integer(general, "snapshot-budget-millis", 1);
        Set<String> ignoredWorlds = readStringList(general, "ignored-worlds");
        Map<String, Boolean> enabledSources = readModuleToggles(general, "modules.sources");
        Map<String, Boolean> enabledMaps = readModuleToggles(general, "modules.maps");

        boolean pulseEnabled = CoreYamlReader.bool(integrations, "flectonepulse.enabled");
        boolean pulseDispatch = CoreYamlReader.bool(integrations, "flectonepulse.message-dispatch");

        String locale = parseLocale(general);
        var activeMessages = loadActiveMessages(directory, locale, backupManager, logger);
        var allLocales = loadAllLocales(directory);
        var localization = new YamlLocalizationBundle(locale, activeMessages, allLocales);
        var commandMessages = CommandMessage.load(activeMessages);

        return new CoreSettings(refreshTicks, fullRescanTicks, entriesPerTick, budgetMillis, locale,
                ignoredWorlds, enabledSources, enabledMaps, pulseEnabled && pulseDispatch,
                backupsEnabled, maxBackups, commandMessages, localization);
    }

    private static String parseLocale(ConfigurationSection general) {
        Object value = general.get("locale");
        if (!(value instanceof String text)) {
            throw new IllegalArgumentException("locale must be a language code");
        }
        String locale = text.strip().replace('-', '_').toLowerCase(Locale.ROOT);
        if (!locale.matches(LOCALE_CODE)) {
            throw new IllegalArgumentException("Invalid language code: " + text);
        }
        return locale;
    }

    private static YamlConfiguration loadActiveMessages(Path directory, String locale,
                                                        @Nullable BackupManager backupManager,
                                                        @Nullable Logger logger)
            throws IOException, InvalidConfigurationException {
        Path localizationDir = Files.createDirectories(directory.resolve("localization"));
        var english = ManagedYamlConfig.builder(
                        localizationDir.resolve("messages_en.yaml"),
                        CoreSettingsLoader.class,
                        "localization/messages_en.yaml")
                .currentVersion(LOCALIZATION_VERSION)
                .syncMissingDefaults(true)
                .warnUnknownTopLevelKeys(false)
                .backupManager(backupManager)
                .logger(logger)
                .load()
                .config();
        var russian = ManagedYamlConfig.builder(
                        localizationDir.resolve("messages_ru.yaml"),
                        CoreSettingsLoader.class,
                        "localization/messages_ru.yaml")
                .currentVersion(LOCALIZATION_VERSION)
                .syncMissingDefaults(true)
                .warnUnknownTopLevelKeys(false)
                .backupManager(backupManager)
                .logger(logger)
                .load()
                .config();

        if (locale.equals("en")) {
            return english;
        }
        if (locale.equals("ru")) {
            var russianWithEnFallback = new YamlConfiguration();
            russianWithEnFallback.load(localizationDir.resolve("messages_ru.yaml").toFile());
            var russianDefaults = bundled("localization/messages_ru.yaml");
            russianDefaults.setDefaults(english);
            russianWithEnFallback.setDefaults(russianDefaults);
            return russianWithEnFallback;
        }
        var messages = new YamlConfiguration();
        messages.load(localizationDir.resolve("messages_" + locale + ".yaml").toFile());
        messages.setDefaults(english);
        return messages;
    }

    private static Map<String, YamlConfiguration> loadAllLocales(Path directory)
            throws IOException, InvalidConfigurationException {
        Map<String, YamlConfiguration> locales = new HashMap<>();
        for (String code : List.of("en", "ru")) {
            locales.put(code, bundled("localization/messages_" + code + ".yaml"));
        }
        Path localizationDir = directory.resolve("localization");
        if (Files.isDirectory(localizationDir)) {
            try (var files = Files.list(localizationDir)) {
                for (Path file : files.filter(Files::isRegularFile).toList()) {
                    var match = LOCALE_FILE.matcher(file.getFileName().toString());
                    if (match.matches()) {
                        String code = match.group(1);
                        try {
                            var loaded = new YamlConfiguration();
                            loaded.load(file.toFile());
                            YamlConfiguration bundledDefault = locales.get(code);
                            if (bundledDefault != null) {
                                loaded.setDefaults(bundledDefault);
                            }
                            locales.put(code, loaded);
                        } catch (IOException | InvalidConfigurationException ignored) {
                            // Keep bundled default (if any) when an unused extra locale file is malformed.
                        }
                    }
                }
            }
        }
        return Map.copyOf(locales);
    }

    private static Map<String, Boolean> readModuleToggles(ConfigurationSection config, String path) {
        ConfigurationSection section = config.getConfigurationSection(path);
        if (section == null) {
            return Map.of();
        }
        Map<String, Boolean> toggles = new LinkedHashMap<>();
        for (String id : section.getKeys(false)) {
            String entryPath = path + "." + id;
            Object raw = config.get(entryPath);
            if (raw instanceof Boolean enabled) {
                toggles.put(id.toLowerCase(Locale.ROOT), enabled);
                continue;
            }
            if (!(raw instanceof ConfigurationSection)) {
                throw CoreYamlReader.invalid(entryPath, "a boolean or section with 'enabled'");
            }
            String enabledPath = entryPath + ".enabled";
            if (config.contains(enabledPath)) {
                toggles.put(id.toLowerCase(Locale.ROOT), CoreYamlReader.bool(config, enabledPath));
            }
        }
        return Map.copyOf(toggles);
    }

    private static Set<String> readStringList(ConfigurationSection config, String path) {
        var value = config.get(path);
        if (value != null && !(value instanceof List<?>)) {
            throw CoreYamlReader.invalid(path, "a list of strings");
        }
        var entries = value instanceof List<?> list ? list : List.of();
        var result = new HashSet<String>();
        for (Object entry : entries) {
            if (!(entry instanceof String text) || text.isBlank()) {
                throw CoreYamlReader.invalid(path, "a list of non-blank strings");
            }
            result.add(text.strip().toLowerCase(Locale.ROOT));
        }
        return Set.copyOf(result);
    }

    private static YamlConfiguration bundled(String name) throws IOException, InvalidConfigurationException {
        byte[] bytes = ManagedYamlConfig.readBundledBytes(CoreSettingsLoader.class, name);
        var config = new YamlConfiguration();
        config.loadFromString(new String(bytes, StandardCharsets.UTF_8));
        return config;
    }
}
