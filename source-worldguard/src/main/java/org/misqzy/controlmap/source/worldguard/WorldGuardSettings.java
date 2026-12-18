package org.misqzy.controlmap.source.worldguard;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;
import java.util.regex.Pattern;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.config.BackupManager;
import org.misqzy.controlmap.core.config.ManagedYamlConfig;
import org.misqzy.controlmap.core.model.ColorRgba;
import org.misqzy.controlmap.core.model.HeightMode;
import org.misqzy.controlmap.core.module.LocalizationBundle;
import org.misqzy.controlmap.core.util.ColorUtil;
import org.misqzy.controlmap.core.util.WildcardMatcher;

public record WorldGuardSettings(
        boolean toolbarButton,
        List<Pattern> ignoredRegions,
        Set<String> ignoredWorlds,
        List<Pattern> hiddenFlags,
        Map<String, LayerConfig> layers,
        Map<String, String> flagNameLabels,
        Map<String, Map<String, String>> flagNameTranslations,
        Map<String, String> flagValueLabels,
        Map<String, Map<String, String>> flagValueTranslations,
        Map<String, String> regionTypeLabels,
        Map<String, Map<String, String>> regionTypeTranslations
) {
    public WorldGuardSettings(boolean toolbarButton, List<Pattern> ignoredRegions,
                              Set<String> ignoredWorlds, Map<String, LayerConfig> layers) {
        this(toolbarButton, ignoredRegions, ignoredWorlds, compileWildcards(DEFAULT_HIDDEN_FLAGS), layers,
                Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of());
    }

    private static final String CONFIG_FILE = "config.yaml";
    static final List<String> DEFAULT_HIDDEN_FLAGS = List.of(
            "controlmap-*",
            "greeting*",
            "farewell*",
            "teleport",
            "spawn",
            "location",
            "blocked-cmds",
            "allowed-cmds",
            "passthrough",
            "receive-chat",
            "send-chat",
            "time-lock",
            "weather-lock",
            "game-mode",
            "command-on-*",
            "console-command-on-*",
            "*-group"
    );
    private static final Map<String, String> BUILTIN_FALLBACKS = Map.of(
            "worldguard.layers.regions.name", "WorldGuard Regions",
            "worldguard.layers.regions.marker-label", "{name}",
            "worldguard.layers.regions.popup",
            "<strong>{name}</strong><br>World: {world}{{#owners}}<br>Owners: {owners}{{/owners}}{{#members}}<br>Members: {members}{{/members}}{{#flags}}<br>Flags: {flags}{{/flags}}",
            "worldguard.layers.pvp-zones.name", "PvP Zones",
            "worldguard.layers.pvp-zones.marker-label", "PvP · {name}",
            "worldguard.layers.pvp-zones.popup",
            "<strong>PvP: {name}</strong><br>Y: {min-y}..{max-y}{{#owners}}<br>Owners: {owners}{{/owners}}"
    );

    public enum ColorSource { FIXED, REGION, OWNER }

    public record CenterIconConfig(
            String iconPath,
            int anchorX,
            int anchorY,
            int width,
            int height,
            String label,
            Map<String, String> labelTranslations
    ) {}

    public record LayerConfig(
            String key,
            String name,
            Map<String, String> nameTranslations,
            boolean hidden,
            int sorting,
            int renderOrder,
            boolean depthTest,
            HeightMode heightMode,
            float yLevel,
            float heightOffset,
            ColorSource colorSource,
            ColorRgba lineColor,
            int lineWidth,
            ColorRgba fillColor,
            List<Pattern> includeRegions,
            List<Pattern> excludeRegions,
            Map<String, String> requiredFlags,
            String markerLabel,
            Map<String, String> markerLabelTranslations,
            String popup,
            Map<String, String> popupTranslations,
            @Nullable CenterIconConfig centerIcon
    ) {
        public String layerId() {
            return "worldguard." + key;
        }

        public boolean matches(WorldGuardRegionSnapshot region) {
            if (!includeRegions.isEmpty() && !matchesAny(includeRegions, region.id())) {
                return false;
            }
            if (matchesAny(excludeRegions, region.id())) {
                return false;
            }
            for (var req : requiredFlags.entrySet()) {
                String actual = region.flags().get(req.getKey());
                if (actual == null || !actual.equalsIgnoreCase(req.getValue())) {
                    return false;
                }
            }
            return true;
        }
    }

    public boolean isRegionIgnored(String id) {
        return id.equalsIgnoreCase("__global__") || matchesAny(ignoredRegions, id);
    }

    public boolean isFlagHidden(String flagName) {
        String lower = flagName.toLowerCase(Locale.ROOT);
        return lower.startsWith("controlmap-") || matchesAny(hiddenFlags, lower);
    }

    public static WorldGuardSettings load(Path moduleDirectory, LocalizationBundle localization,
                                          Set<String> globalIgnoredWorlds)
            throws IOException, InvalidConfigurationException {
        return load(moduleDirectory, localization, globalIgnoredWorlds, null, null);
    }

    public static WorldGuardSettings load(Path moduleDirectory, LocalizationBundle localization,
                                          Set<String> globalIgnoredWorlds,
                                          @Nullable BackupManager backupManager, @Nullable Logger logger)
            throws IOException, InvalidConfigurationException {
        Files.createDirectories(moduleDirectory);
        var yaml = ManagedYamlConfig.builder(
                        moduleDirectory.resolve(CONFIG_FILE), WorldGuardSettings.class, "modules/worldguard/" + CONFIG_FILE)
                .currentVersion(1)
                .syncMissingDefaults(true)
                .attachDefaults(false)
                .skipDefaultSyncPrefix("layers")
                .backupManager(backupManager)
                .logger(logger)
                .load()
                .config();

        boolean toolbarButton = yaml.getBoolean("toolbar-button", true);
        List<Pattern> ignoredRegions = compileWildcards(yaml.getStringList("ignored-regions"));
        var ignoredWorlds = new java.util.HashSet<String>();
        globalIgnoredWorlds.forEach(w -> {
            if (w != null && !w.isBlank()) {
                ignoredWorlds.add(w.strip().toLowerCase(Locale.ROOT));
            }
        });
        yaml.getStringList("ignored-worlds").forEach(w -> {
            if (w != null && !w.isBlank()) {
                ignoredWorlds.add(w.strip().toLowerCase(Locale.ROOT));
            }
        });
        List<String> rawHiddenFlags = yaml.contains("hidden-flags", true)
                ? yaml.getStringList("hidden-flags")
                : DEFAULT_HIDDEN_FLAGS;
        List<Pattern> hiddenFlags = compileWildcards(rawHiddenFlags);

        Map<String, LayerConfig> layers = new LinkedHashMap<>();
        ConfigurationSection layersSec = yaml.getConfigurationSection("layers");
        if (layersSec != null) {
            for (String rawKey : layersSec.getKeys(false)) {
                ConfigurationSection sec = layersSec.getConfigurationSection(rawKey);
                if (sec == null) {
                    continue;
                }
                String key = rawKey.strip().toLowerCase(Locale.ROOT);
                String nameKey = sec.getString("name", "worldguard.layers." + key + ".name");
                String displayName = resolveLocalized(localization, nameKey, sec.contains("name", true) ? nameKey : key);
                Map<String, String> translations = localization.translations(nameKey);
                boolean hidden = sec.getBoolean("hidden-by-default", false);
                int sorting = sec.getInt("sorting", 60);
                int renderOrder = sec.getInt("render-order", 15);
                boolean depthTest = sec.getBoolean("depth-test", false);
                HeightMode heightMode = parseHeightMode(sec.getString("height.mode", "fixed"));
                float yLevel = round(sec.getDouble("height.level", 64.0), 64.0f);
                float heightOffset = round(sec.getDouble("height.offset", 0.2), 0.2f);
                ColorSource colorSource = parseColorSource(sec.getString("style.color-source", "region"));
                ColorRgba lineColor = parseColor(sec, "style.line", 0x3498DB, 1.0f);
                int lineWidth = Math.max(0, sec.getInt("style.line.width", 2));
                ColorRgba fillColor = parseColor(sec, "style.fill", 0x3498DB, 0.25f);
                List<Pattern> include = compileWildcards(sec.getStringList("include-regions"));
                List<Pattern> exclude = compileWildcards(sec.getStringList("exclude-regions"));
                Map<String, String> requiredFlags = readFlags(sec.getConfigurationSection("required-flags"));
                String labelKey = sec.getString("marker-label", "worldguard.layers." + key + ".marker-label");
                String markerLabel = resolveLocalized(localization, labelKey,
                        sec.contains("marker-label", true) ? labelKey : "{id}");
                Map<String, String> labelTranslations = localization.translations(labelKey);
                String popupKey = sec.getString("popup", "worldguard.layers." + key + ".popup");
                String popup = resolveLocalized(localization, popupKey,
                        sec.contains("popup", true) ? popupKey : "<strong>{id}</strong>");
                Map<String, String> popupTranslations = localization.translations(popupKey);
                CenterIconConfig centerIcon = readCenterIcon(sec.getConfigurationSection("center-icon"),
                        localization, markerLabel, labelTranslations);

                layers.put(key, new LayerConfig(
                        key, displayName, translations, hidden, sorting, renderOrder, depthTest,
                        heightMode, yLevel, heightOffset, colorSource, lineColor, lineWidth, fillColor,
                        include, exclude, requiredFlags, markerLabel, labelTranslations, popup, popupTranslations,
                        centerIcon
                ));
            }
        }
        return new WorldGuardSettings(
                toolbarButton,
                List.copyOf(ignoredRegions),
                Set.copyOf(ignoredWorlds),
                List.copyOf(hiddenFlags),
                Map.copyOf(layers),
                localization.section("worldguard.flags"),
                localization.sectionTranslations("worldguard.flags"),
                localization.section("worldguard.flag-values"),
                localization.sectionTranslations("worldguard.flag-values"),
                localization.section("worldguard.region-types"),
                localization.sectionTranslations("worldguard.region-types")
        );
    }

    private static String resolveLocalized(LocalizationBundle localization, String key, String fallback) {
        return localization.findText(key).orElseGet(() -> BUILTIN_FALLBACKS.getOrDefault(key, fallback));
    }

    private static boolean matchesAny(List<Pattern> patterns, String text) {
        return WildcardMatcher.matchesAny(patterns, text);
    }

    static List<Pattern> compileWildcards(List<String> raw) {
        return WildcardMatcher.compile(raw);
    }

    private static @Nullable CenterIconConfig readCenterIcon(@Nullable ConfigurationSection sec,
                                                             LocalizationBundle localization,
                                                             String fallbackLabel,
                                                             Map<String, String> fallbackTranslations) {
        if (sec == null) {
            return null;
        }
        String rawPath = sec.getString("icon");
        if (rawPath == null || rawPath.isBlank()) {
            return null;
        }
        String iconPath = rawPath.strip().replace('\\', '/');
        if (!isRelativeIconPath(iconPath)) {
            throw new IllegalArgumentException("Invalid WorldGuard center-icon path: " + rawPath);
        }
        int anchorX = sec.getInt("anchor-x", 16);
        int anchorY = sec.getInt("anchor-y", 32);
        int width = Math.max(0, sec.getInt("width", 0));
        int height = Math.max(0, sec.getInt("height", 0));
        String label = fallbackLabel;
        Map<String, String> labelTranslations = fallbackTranslations;
        if (sec.contains("label", true)) {
            String key = sec.getString("label", fallbackLabel);
            label = localization.findText(key).orElse(key);
            labelTranslations = localization.translations(key);
        }
        return new CenterIconConfig(iconPath, anchorX, anchorY, width, height, label, labelTranslations);
    }

    private static Map<String, String> readFlags(@Nullable ConfigurationSection sec) {
        if (sec == null) {
            return Map.of();
        }
        Map<String, String> flags = new LinkedHashMap<>();
        for (String key : sec.getKeys(false)) {
            Object value = sec.get(key);
            if (value != null) {
                flags.put(key.strip().toLowerCase(Locale.ROOT), String.valueOf(value).strip());
            }
        }
        return Map.copyOf(flags);
    }

    private static HeightMode parseHeightMode(String raw) {
        return switch (raw.strip().toLowerCase(Locale.ROOT)) {
            case "fixed" -> HeightMode.FIXED;
            case "extrude", "region-extrude" -> HeightMode.EXTRUDE;
            default -> HeightMode.SPAWN;
        };
    }

    private static ColorSource parseColorSource(String raw) {
        return switch (raw.strip().toLowerCase(Locale.ROOT)) {
            case "fixed" -> ColorSource.FIXED;
            case "owner" -> ColorSource.OWNER;
            default -> ColorSource.REGION;
        };
    }

    private static boolean isRelativeIconPath(String value) {
        try {
            URI uri = URI.create(value);
            String path = uri.getPath();
            return !uri.isAbsolute() && uri.getRawAuthority() == null
                    && uri.getRawQuery() == null && uri.getRawFragment() == null
                    && path != null && !path.isBlank()
                    && !path.startsWith("/") && !path.contains("\\")
                    && !Arrays.asList(path.split("/")).contains("..");
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    private static ColorRgba parseColor(ConfigurationSection sec, String path, int defaultRgb, float defaultOpacity) {
        String raw = sec.getString(path + ".color");
        String trimmed = raw == null ? null : raw.strip();
        var embeddedOpacity = ColorUtil.embeddedOpacity(trimmed);
        int rgb = embeddedOpacity.isPresent() && trimmed != null
                ? Integer.parseInt(trimmed.substring(1, 7), 16)
                : defaultRgb;
        Object rawOpacity = sec.contains(path + ".opacity", true) ? sec.get(path + ".opacity") : null;
        double opacity = rawOpacity instanceof Number number
                ? number.doubleValue()
                : embeddedOpacity.orElse(defaultOpacity);
        if (!Double.isFinite(opacity)) {
            opacity = defaultOpacity;
        }
        opacity = Math.clamp(opacity, 0.0, 1.0);
        return new ColorRgba(rgb, round(opacity, defaultOpacity));
    }

    private static float round(double value, float fallback) {
        if (!Double.isFinite(value)) {
            return fallback;
        }
        return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP).floatValue();
    }
}
