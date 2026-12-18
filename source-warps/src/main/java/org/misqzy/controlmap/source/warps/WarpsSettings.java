package org.misqzy.controlmap.source.warps;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;
import java.util.regex.Pattern;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.config.BackupManager;
import org.misqzy.controlmap.core.config.ManagedYamlConfig;
import org.misqzy.controlmap.core.module.LocalizationBundle;
import org.misqzy.controlmap.core.util.WildcardMatcher;

public record WarpsSettings(
        boolean toolbarButton,
        List<Pattern> ignoredWarps,
        Set<String> ignoredWorlds,
        String layerName,
        Map<String, String> layerNameTranslations,
        boolean hiddenByDefault,
        int sorting,
        int renderOrder,
        String markerLabel,
        Map<String, String> markerLabelTranslations,
        String popup,
        Map<String, String> popupTranslations,
        double minDistance,
        double maxDistance,
        String iconPath,
        int anchorX,
        int anchorY,
        int iconWidth,
        int iconHeight
) {
    private static final String CONFIG_FILE = "config.yaml";
    private static final String DEFAULT_POPUP =
            "<strong>{name}</strong>{{#description}}<br>{description}{{/description}}<br>World: {world}<br>Coords: {x}, {y}, {z}<br>Source: {provider}";

    public boolean isWarpIgnored(String name) {
        return WildcardMatcher.matchesAny(ignoredWarps, name);
    }

    public boolean isWorldIgnored(String worldName) {
        return ignoredWorlds.contains(worldName.toLowerCase(Locale.ROOT));
    }

    public static WarpsSettings load(Path moduleDirectory, LocalizationBundle localization, Set<String> globalIgnoredWorlds)
            throws IOException, InvalidConfigurationException {
        return load(moduleDirectory, localization, globalIgnoredWorlds, null, null);
    }

    public static WarpsSettings load(Path moduleDirectory, LocalizationBundle localization, Set<String> globalIgnoredWorlds,
                                     @Nullable BackupManager backupManager, @Nullable Logger logger)
            throws IOException, InvalidConfigurationException {
        Files.createDirectories(moduleDirectory);
        var yaml = ManagedYamlConfig.builder(
                        moduleDirectory.resolve(CONFIG_FILE), WarpsSettings.class, "modules/warps/" + CONFIG_FILE)
                .currentVersion(1)
                .syncMissingDefaults(true)
                .backupManager(backupManager)
                .logger(logger)
                .load()
                .config();

        boolean toolbarButton = yaml.getBoolean("toolbar-button", true);
        List<Pattern> ignoredWarps = WildcardMatcher.compile(yaml.getStringList("ignored-warps"));
        var ignoredWorlds = new HashSet<String>();
        globalIgnoredWorlds.forEach(w -> ignoredWorlds.add(w.toLowerCase(Locale.ROOT)));
        yaml.getStringList("ignored-worlds").forEach(w -> {
            if (w != null && !w.isBlank()) {
                ignoredWorlds.add(w.strip().toLowerCase(Locale.ROOT));
            }
        });

        String nameKey = yaml.getString("layer.name", "warps.layer.name");
        String layerName = resolveLocalized(yaml, "layer.name", "warps.layer.name", localization, "Warps");
        Map<String, String> layerTranslations = localization.translations(nameKey);
        boolean hidden = yaml.getBoolean("layer.hidden-by-default", false);
        int sorting = yaml.getInt("layer.sorting", 70);
        int renderOrder = yaml.getInt("layer.render-order", 80);

        String labelKey = yaml.getString("layer.marker-label", "warps.layer.marker-label");
        String markerLabel = resolveLocalized(yaml, "layer.marker-label", "warps.layer.marker-label", localization, "{name}");
        Map<String, String> labelTranslations = localization.translations(labelKey);

        String popupKey = yaml.getString("layer.popup", "warps.layer.popup");
        String popup = resolveLocalized(yaml, "layer.popup", "warps.layer.popup", localization, DEFAULT_POPUP);
        Map<String, String> popupTranslations = localization.translations(popupKey);

        double rawMinDist = yaml.getDouble("layer.distance.min", 0.0);
        double rawMaxDist = yaml.getDouble("layer.distance.max", 0.0);
        double minDist = Double.isFinite(rawMinDist) ? Math.max(0.0, rawMinDist) : 0.0;
        double maxDist = Double.isFinite(rawMaxDist) ? Math.max(0.0, rawMaxDist) : 0.0;
        String iconPath = normalizeIconPath(
                yaml.getString("layer.icon.path", "control-map/warps/warp.png"),
                "control-map/warps/warp.png");
        int anchorX = yaml.getInt("layer.icon.anchor-x", 13);
        int anchorY = yaml.getInt("layer.icon.anchor-y", 26);
        int width = Math.max(0, Math.min(512, yaml.getInt("layer.icon.width", 26)));
        int height = Math.max(0, Math.min(512, yaml.getInt("layer.icon.height", 26)));

        return new WarpsSettings(
                toolbarButton, List.copyOf(ignoredWarps), Set.copyOf(ignoredWorlds),
                layerName, layerTranslations, hidden, sorting, renderOrder,
                markerLabel, labelTranslations, popup, popupTranslations,
                minDist, maxDist, iconPath, anchorX, anchorY, width, height
        );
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

    private static String resolveLocalized(YamlConfiguration yaml, String path, String defaultKey,
                                           LocalizationBundle localization, String fallback) {
        String configured = yaml.getString(path, defaultKey);
        return localization.findText(configured).orElse(configured.equals(defaultKey) ? fallback : configured);
    }
}
