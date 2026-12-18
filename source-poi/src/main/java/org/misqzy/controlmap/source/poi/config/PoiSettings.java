package org.misqzy.controlmap.source.poi.config;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.logging.Logger;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.config.BackupManager;
import org.misqzy.controlmap.core.config.ManagedYamlConfig;
import org.misqzy.controlmap.core.module.LocalizationBundle;
import org.misqzy.controlmap.source.poi.model.PoiAction;
import org.misqzy.controlmap.source.poi.model.PoiIcon;
import org.misqzy.controlmap.source.poi.model.PoiType;

public record PoiSettings(
        boolean toolbarButton,
        String storageBackend,
        boolean dialogsEnabled,
        String dialogMode,
        int cooldownSeconds,
        int maxNameLength,
        int maxDescriptionLength,
        boolean respectProtections,
        Set<String> ignoredWorlds,
        Set<String> availableLocales,
        Map<String, PoiType> types,
        Map<PoiCommandMessage, String> commandMessages
) {
    public PoiSettings {
        storageBackend = normalizeStorageBackend(storageBackend);
        dialogMode = normalizeDialogMode(dialogMode);
    }

    public PoiSettings(
            boolean toolbarButton,
            boolean dialogsEnabled,
            String dialogMode,
            int cooldownSeconds,
            int maxNameLength,
            int maxDescriptionLength,
            boolean respectProtections,
            Set<String> ignoredWorlds,
            Set<String> availableLocales,
            Map<String, PoiType> types,
            Map<PoiCommandMessage, String> commandMessages
    ) {
        this(toolbarButton, "yaml", dialogsEnabled, dialogMode, cooldownSeconds, maxNameLength,
                maxDescriptionLength, respectProtections, ignoredWorlds, availableLocales, types, commandMessages);
    }

    public PoiSettings(
            boolean toolbarButton,
            boolean dialogsEnabled,
            String dialogMode,
            int cooldownSeconds,
            int maxNameLength,
            int maxDescriptionLength,
            Set<String> ignoredWorlds,
            Set<String> availableLocales,
            Map<String, PoiType> types,
            Map<PoiCommandMessage, String> commandMessages
    ) {
        this(toolbarButton, "yaml", dialogsEnabled, dialogMode, cooldownSeconds, maxNameLength, maxDescriptionLength,
                true, ignoredWorlds, availableLocales, types, commandMessages);
    }

    public PoiSettings(
            boolean toolbarButton,
            boolean dialogsEnabled,
            int cooldownSeconds,
            int maxNameLength,
            int maxDescriptionLength,
            Set<String> ignoredWorlds,
            Set<String> availableLocales,
            Map<String, PoiType> types,
            Map<PoiCommandMessage, String> commandMessages
    ) {
        this(toolbarButton, "yaml", dialogsEnabled, "auto", cooldownSeconds, maxNameLength, maxDescriptionLength,
                true, ignoredWorlds, availableLocales, types, commandMessages);
    }

    public PoiSettings(
            boolean toolbarButton,
            int cooldownSeconds,
            int maxNameLength,
            Set<String> ignoredWorlds,
            Set<String> availableLocales,
            Map<String, PoiType> types,
            Map<PoiCommandMessage, String> commandMessages
    ) {
        this(toolbarButton, "yaml", true, "auto", cooldownSeconds, maxNameLength, 160,
                true, ignoredWorlds, availableLocales, types, commandMessages);
    }

    public static String normalizeStorageBackend(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return "auto";
        }
        return switch (raw.strip().toLowerCase(Locale.ROOT)) {
            case "auto", "default", "inherit" -> "auto";
            case "sqlite", "sqlite3", "db" -> "sqlite";
            case "mysql" -> "mysql";
            case "mariadb" -> "mariadb";
            default -> "yaml";
        };
    }

    public boolean effectiveDialogsEnabled() {
        return dialogsEnabled && !"text".equals(dialogMode);
    }

    public boolean preferCommandDialogs() {
        return "command".equals(dialogMode);
    }

    public static String normalizeDialogMode(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return "auto";
        }
        return switch (raw.strip().toLowerCase(Locale.ROOT)) {
            case "command", "commands", "proxy", "spigot" -> "command";
            case "callback", "paper" -> "callback";
            case "text", "off", "disabled", "none" -> "text";
            default -> "auto";
        };
    }

    private static final String CONFIG_FILE = "config.yaml";
    private static final String TYPES_FILE = "poi-types.yaml";
    private static final String LOCALE_CODE = "[a-z]{2,3}(?:_[a-z0-9]{2,8})*";
    private static final String SAFE_ID = "[a-z0-9][a-z0-9_-]*";
    private static final String DEFAULT_POPUP = "<strong>{name}</strong>{{#description}}<br>{description}{{/description}}<br>{type}<br>Owner: {owner}";

    public Optional<PoiType> findType(String id) {
        return Optional.ofNullable(types.get(id.toLowerCase(Locale.ROOT)));
    }

    public static boolean isValidLocaleCode(String locale) {
        return PoiType.normalizeLocale(locale).matches(LOCALE_CODE);
    }

    public static PoiSettings load(Path moduleDirectory, LocalizationBundle localization, Set<String> ignoredWorlds)
            throws IOException, InvalidConfigurationException {
        return load(moduleDirectory, localization, ignoredWorlds, null, null);
    }

    public static PoiSettings load(Path moduleDirectory, LocalizationBundle localization, Set<String> ignoredWorlds,
                                   @Nullable BackupManager backupManager, @Nullable Logger logger)
            throws IOException, InvalidConfigurationException {
        Files.createDirectories(moduleDirectory);
        var general = ManagedYamlConfig.builder(
                        moduleDirectory.resolve(CONFIG_FILE), PoiSettings.class, "modules/poi/" + CONFIG_FILE)
                .currentVersion(1)
                .syncMissingDefaults(true)
                .backupManager(backupManager)
                .logger(logger)
                .load()
                .config();
        var poiTypesYaml = ManagedYamlConfig.builder(
                        moduleDirectory.resolve(TYPES_FILE), PoiSettings.class, "modules/poi/" + TYPES_FILE)
                .currentVersion(1)
                .syncMissingDefaults(false)
                .attachDefaults(false)
                .skipDefaultSyncPrefix("types")
                .backupManager(backupManager)
                .logger(logger)
                .load()
                .config();

        boolean toolbarButton = general.getBoolean("toolbar-button", true);
        String storageBackend = normalizeStorageBackend(general.getString("storage", "auto"));
        boolean dialogsEnabled = general.getBoolean("dialogs.enabled", true);
        String dialogMode = normalizeDialogMode(general.getString("dialogs.mode", "auto"));
        int cooldownSeconds = Math.max(0, general.getInt("cooldown-seconds", 0));
        int maxNameLength = Math.max(0, general.getInt("max-name-length", 64));
        int maxDescriptionLength = Math.max(0, general.getInt("max-description-length", 160));
        boolean respectProtections = general.getBoolean("respect-protections", true);

        var typesSection = poiTypesYaml.getConfigurationSection("types");
        Map<String, PoiType> types = loadTypes(typesSection, localization);

        var messages = new EnumMap<PoiCommandMessage, String>(PoiCommandMessage.class);
        for (PoiCommandMessage key : PoiCommandMessage.values()) {
            messages.put(key, localization.text(key.localizationKey(), key.fallback()));
        }

        Set<String> normalizedIgnoredWorlds = ignoredWorlds.stream()
                .filter(w -> w != null && !w.isBlank())
                .map(w -> w.strip().toLowerCase(Locale.ROOT))
                .collect(java.util.stream.Collectors.toUnmodifiableSet());

        return new PoiSettings(
                toolbarButton,
                storageBackend,
                dialogsEnabled,
                dialogMode,
                cooldownSeconds,
                maxNameLength,
                maxDescriptionLength,
                respectProtections,
                normalizedIgnoredWorlds,
                localization.availableLocales(),
                Collections.unmodifiableMap(types),
                Collections.unmodifiableMap(messages)
        );
    }

    private static Map<String, PoiType> loadTypes(@Nullable ConfigurationSection section, LocalizationBundle localization) {
        if (section == null) {
            return Map.of();
        }
        Map<String, PoiType> types = new LinkedHashMap<>();
        int defaultSorting = 50;
        for (String rawKey : section.getKeys(false)) {
            ConfigurationSection typeSec = section.getConfigurationSection(rawKey);
            if (typeSec == null) {
                throw new IllegalArgumentException("types." + rawKey + " must be a configuration section");
            }
            String id = rawKey.strip().toLowerCase(Locale.ROOT);
            if (!id.matches(SAFE_ID)) {
                throw new IllegalArgumentException("Invalid POI type id: '" + rawKey + "' (allowed: a-z, 0-9, _, -)");
            }
            types.put(id, loadType(id, typeSec, defaultSorting++, localization));
        }
        return types;
    }

    private static PoiType loadType(String id, ConfigurationSection typeSec, int defaultSorting,
                                    LocalizationBundle localization) {
        String permission = optionalString(typeSec, "permission", "controlmap.poi.type." + id);
        Map<PoiAction, String> actionPermissions = loadActionPermissions(typeSec);
        Set<String> allowedWorlds = lowerCaseSet(typeSec, "allowed-worlds");
        Set<String> ignoredWorlds = lowerCaseSet(typeSec, "ignored-worlds");
        int maxPerPlayer = typeSec.getInt("max-per-player", -1);

        String nameKey = optionalString(typeSec, "name-key", "poi.types." + id + ".name");
        Map<String, String> locales = localization.translations(nameKey);
        boolean explicitDefaultName = typeSec.contains("default-name", true);
        boolean explicitNameKey = typeSec.contains("name-key", true);
        String defaultName;
        if (explicitDefaultName && !explicitNameKey) {
            defaultName = optionalString(typeSec, "default-name", id);
        } else {
            defaultName = localization.findText(nameKey)
                    .orElseGet(() -> optionalString(typeSec, "default-name", id));
        }

        ConfigurationSection layerSec = typeSec.getConfigurationSection("layer");
        boolean explicitLayerName = layerSec != null && layerSec.contains("name", true);
        String layerNameKey = explicitLayerName
                ? optionalString(layerSec, "name", "poi.types." + id + ".layer")
                : "poi.types." + id + ".layer";
        Map<String, String> layerLocales = localization.translations(layerNameKey);
        String layerName = localization.findText(layerNameKey)
                .orElse(explicitLayerName ? layerNameKey : defaultName);
        boolean layerHidden = layerSec != null && layerSec.getBoolean("hidden", false);
        int layerSorting = layerSec != null ? layerSec.getInt("sorting", defaultSorting) : defaultSorting;

        ConfigurationSection distanceSec = typeSec.getConfigurationSection("distance");
        double rawMinDist = distanceSec != null ? distanceSec.getDouble("min", 0.0) : 0.0;
        double rawMaxDist = distanceSec != null ? distanceSec.getDouble("max", 0.0) : 0.0;
        double minDistance = Double.isFinite(rawMinDist) ? Math.max(0.0, rawMinDist) : 0.0;
        double maxDistance = Double.isFinite(rawMaxDist) ? Math.max(0.0, rawMaxDist) : 0.0;

        String popupKey = optionalString(typeSec, "popup", "poi.types." + id + ".popup");
        Map<String, String> popupLocales = localization.translations(popupKey);
        String popup = localization.findText(popupKey)
                .orElse(typeSec.contains("popup", true) ? popupKey : DEFAULT_POPUP);

        Map<String, PoiIcon> icons = loadIcons(id, typeSec);
        String defaultIcon = optionalString(typeSec, "default-icon", icons.keySet().iterator().next())
                .toLowerCase(Locale.ROOT);

        double createCost = typeSec.getDouble("cost-create", 0.0);
        double moveCost = typeSec.getDouble("cost-move", 0.0);

        return new PoiType(
                id, permission, actionPermissions, allowedWorlds, ignoredWorlds, defaultName, locales, icons, defaultIcon,
                layerName, layerLocales, layerHidden, layerSorting,
                minDistance, maxDistance, maxPerPlayer, popup, popupLocales,
                createCost, moveCost
        );
    }

    private static Map<PoiAction, String> loadActionPermissions(ConfigurationSection typeSec) {
        ConfigurationSection permSec = typeSec.getConfigurationSection("permissions");
        if (permSec == null) {
            return Map.of();
        }
        Map<PoiAction, String> map = new EnumMap<>(PoiAction.class);
        for (PoiAction action : PoiAction.values()) {
            String value = permSec.getString(action.key());
            if (value != null && !value.isBlank()) {
                map.put(action, value.strip());
            }
        }
        return map;
    }

    private static Map<String, PoiIcon> loadIcons(String typeId, ConfigurationSection typeSec) {
        ConfigurationSection iconsSec = typeSec.getConfigurationSection("icons");
        if (iconsSec == null || iconsSec.getKeys(false).isEmpty()) {
            throw new IllegalArgumentException("POI type '" + typeId + "' must define at least one icon under 'icons'");
        }
        Map<String, PoiIcon> icons = new LinkedHashMap<>();
        for (String rawIconId : iconsSec.getKeys(false)) {
            String iconId = rawIconId.strip().toLowerCase(Locale.ROOT);
            if (!iconId.matches(SAFE_ID)) {
                throw new IllegalArgumentException("Invalid POI icon id '" + rawIconId + "' for type '" + typeId + "'");
            }
            ConfigurationSection iconSec = iconsSec.getConfigurationSection(rawIconId);
            if (iconSec == null) {
                throw new IllegalArgumentException("types." + typeId + ".icons." + rawIconId + " must be a section");
            }
            String rawPath = iconSec.getString("path");
            if (rawPath == null || rawPath.isBlank()) {
                throw new IllegalArgumentException("types." + typeId + ".icons." + rawIconId + ".path must be non-blank");
            }
            String path = normalizeIconPath(rawPath);
            int anchorX = iconSec.getInt("anchor-x", 16);
            int anchorY = iconSec.getInt("anchor-y", 32);
            int width = Math.max(0, iconSec.getInt("width", 0));
            int height = Math.max(0, iconSec.getInt("height", 0));
            icons.put(iconId, new PoiIcon(iconId, path, anchorX, anchorY, width, height));
        }
        return icons;
    }

    public static String normalizeIconPath(String rawPath) {
        String normalized = rawPath.strip().replace('\\', '/');
        while (normalized.startsWith("./")) {
            normalized = normalized.substring(2);
        }
        try {
            URI uri = URI.create(normalized);
            String path = uri.getPath();
            if (uri.isAbsolute() || uri.getRawAuthority() != null
                    || uri.getRawQuery() != null || uri.getRawFragment() != null
                    || path == null || path.isBlank()
                    || path.startsWith("/") || Arrays.asList(path.split("/")).contains("..")) {
                throw new IllegalArgumentException("Invalid POI icon path: " + rawPath);
            }
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("Invalid POI icon path: " + rawPath, exception);
        }
        return normalized;
    }

    private static String optionalString(ConfigurationSection section, String path, String fallback) {
        String value = section.getString(path);
        return value == null || value.isBlank() ? fallback : value.strip();
    }

    private static Set<String> lowerCaseSet(ConfigurationSection section, String path) {
        var list = section.getStringList(path);
        if (list.isEmpty()) {
            return Set.of();
        }
        var result = new HashSet<String>();
        for (String item : list) {
            if (item != null && !item.isBlank()) {
                result.add(item.strip().toLowerCase(Locale.ROOT));
            }
        }
        return Set.copyOf(result);
    }
}
