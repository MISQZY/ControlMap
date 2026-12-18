package org.misqzy.controlmap.source.skyblock;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.config.BackupManager;
import org.misqzy.controlmap.core.config.ManagedYamlConfig;
import org.misqzy.controlmap.core.model.ColorRgba;
import org.misqzy.controlmap.core.model.HeightMode;
import org.misqzy.controlmap.core.module.LocalizationBundle;
import org.misqzy.controlmap.core.util.ColorUtil;

public record SkyBlockSettings(
        boolean toolbarButton,
        Set<String> ignoredWorlds,
        int memberListLimit,
        String layerName,
        Map<String, String> layerNameTranslations,
        boolean hiddenByDefault,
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
        boolean centerIconEnabled,
        String iconPath,
        int anchorX,
        int anchorY,
        int iconWidth,
        int iconHeight,
        String markerLabel,
        Map<String, String> markerLabelTranslations,
        String popup,
        Map<String, String> popupTranslations
) {
    public enum ColorSource { OWNER, ISLAND, FIXED }

    private static final String CONFIG_FILE = "config.yaml";
    private static final String DEFAULT_POPUP =
            "<strong>{name}</strong><br>Owner: {owner}{{#level}}<br>Level: {level}{{/level}}{{#worth}}<br>Worth: {worth}{{/worth}}{{#members}}<br>Members ({member-count}): {members}{{/members}}";

    public boolean isWorldIgnored(String worldName) {
        return ignoredWorlds.contains(worldName.toLowerCase(Locale.ROOT));
    }

    public static SkyBlockSettings load(Path moduleDirectory, LocalizationBundle localization, Set<String> globalIgnoredWorlds)
            throws IOException, InvalidConfigurationException {
        return load(moduleDirectory, localization, globalIgnoredWorlds, null, null);
    }

    public static SkyBlockSettings load(Path moduleDirectory, LocalizationBundle localization, Set<String> globalIgnoredWorlds,
                                        @Nullable BackupManager backupManager, @Nullable Logger logger)
            throws IOException, InvalidConfigurationException {
        Files.createDirectories(moduleDirectory);
        var yaml = ManagedYamlConfig.builder(
                        moduleDirectory.resolve(CONFIG_FILE), SkyBlockSettings.class, "modules/skyblock/" + CONFIG_FILE)
                .currentVersion(1)
                .syncMissingDefaults(true)
                .backupManager(backupManager)
                .logger(logger)
                .load()
                .config();

        boolean toolbarButton = yaml.getBoolean("toolbar-button", true);
        var ignoredWorlds = new HashSet<String>();
        globalIgnoredWorlds.forEach(w -> ignoredWorlds.add(w.toLowerCase(Locale.ROOT)));
        yaml.getStringList("ignored-worlds").forEach(w -> {
            if (w != null && !w.isBlank()) {
                ignoredWorlds.add(w.strip().toLowerCase(Locale.ROOT));
            }
        });
        int memberListLimit = Math.max(0, yaml.getInt("member-list-limit", 12));

        String nameKey = yaml.getString("layer.name", "skyblock.layer.name");
        String layerName = resolveLocalized(yaml, "layer.name", "skyblock.layer.name", localization, "SkyBlock Islands");
        Map<String, String> layerTranslations = localization.translations(nameKey);
        boolean hidden = yaml.getBoolean("layer.hidden-by-default", false);
        int sorting = yaml.getInt("layer.sorting", 65);
        int renderOrder = yaml.getInt("layer.render-order", 20);
        boolean depthTest = yaml.getBoolean("layer.depth-test", false);

        HeightMode heightMode = switch (yaml.getString("layer.height.mode", "spawn").strip().toLowerCase(Locale.ROOT)) {
            case "fixed" -> HeightMode.FIXED;
            case "extrude" -> HeightMode.EXTRUDE;
            default -> HeightMode.SPAWN;
        };
        double rawYLevel = yaml.getDouble("layer.height.level", 100.0);
        double rawHeightOffset = yaml.getDouble("layer.height.offset", 0.25);
        float yLevel = Double.isFinite(rawYLevel) ? (float) rawYLevel : 100.0f;
        float heightOffset = Double.isFinite(rawHeightOffset) ? (float) rawHeightOffset : 0.25f;

        ColorSource colorSource = switch (yaml.getString("layer.style.color-source", "owner").strip().toLowerCase(Locale.ROOT)) {
            case "island" -> ColorSource.ISLAND;
            case "fixed" -> ColorSource.FIXED;
            default -> ColorSource.OWNER;
        };
        int lineRgb = parseRgb(yaml.getString("layer.style.line.color"), 0x22C55E);
        float lineOpacity = clampOpacity(yaml.getDouble("layer.style.line.opacity", 1.0));
        int lineWidth = Math.max(0, Math.min(20, yaml.getInt("layer.style.line.width", 2)));
        int fillRgb = parseRgb(yaml.getString("layer.style.fill.color"), 0x22C55E);
        float fillOpacity = clampOpacity(yaml.getDouble("layer.style.fill.opacity", 0.22));

        boolean centerIconEnabled = yaml.getBoolean("layer.center-icon.enabled", true);
        String iconPath = normalizeIconPath(
                yaml.getString("layer.center-icon.path", "control-map/skyblock/island.png"),
                "control-map/skyblock/island.png");
        int anchorX = yaml.getInt("layer.center-icon.anchor-x", 13);
        int anchorY = yaml.getInt("layer.center-icon.anchor-y", 26);
        int width = Math.max(0, Math.min(512, yaml.getInt("layer.center-icon.width", 26)));
        int height = Math.max(0, Math.min(512, yaml.getInt("layer.center-icon.height", 26)));

        String labelKey = yaml.getString("layer.marker-label", "skyblock.layer.marker-label");
        String markerLabel = resolveLocalized(yaml, "layer.marker-label", "skyblock.layer.marker-label", localization, "{name}");
        Map<String, String> labelTranslations = localization.translations(labelKey);

        String popupKey = yaml.getString("layer.popup", "skyblock.layer.popup");
        String popup = resolveLocalized(yaml, "layer.popup", "skyblock.layer.popup", localization, DEFAULT_POPUP);
        Map<String, String> popupTranslations = localization.translations(popupKey);

        return new SkyBlockSettings(
                toolbarButton, Set.copyOf(ignoredWorlds), memberListLimit,
                layerName, layerTranslations, hidden, sorting, renderOrder, depthTest,
                heightMode, yLevel, heightOffset, colorSource,
                new ColorRgba(lineRgb, lineOpacity), lineWidth,
                new ColorRgba(fillRgb, fillOpacity),
                centerIconEnabled, iconPath, anchorX, anchorY, width, height,
                markerLabel, labelTranslations, popup, popupTranslations
        );
    }

    private static int parseRgb(@Nullable String raw, int fallback) {
        return ColorUtil.parseHexRgb(raw, fallback);
    }

    static String normalizeIconPath(@Nullable String rawPath, String fallback) {
        if (rawPath == null || rawPath.isBlank()) {
            return fallback;
        }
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
                return fallback;
            }
        } catch (IllegalArgumentException ignored) {
            return fallback;
        }
        return normalized;
    }

    private static float clampOpacity(double raw) {
        if (!Double.isFinite(raw)) {
            return 1.0f;
        }
        return (float) Math.clamp(raw, 0.0, 1.0);
    }

    private static String resolveLocalized(YamlConfiguration yaml, String path, String defaultKey,
                                           LocalizationBundle localization, String fallback) {
        String configured = yaml.getString(path, defaultKey);
        return localization.findText(configured).orElse(configured.equals(defaultKey) ? fallback : configured);
    }
}
