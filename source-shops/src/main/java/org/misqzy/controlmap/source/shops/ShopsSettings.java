package org.misqzy.controlmap.source.shops;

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
import org.misqzy.controlmap.core.module.LocalizationBundle;

public record ShopsSettings(
        boolean toolbarButton,
        Set<String> ignoredWorlds,
        boolean showOutOfStock,
        boolean hideUnlimited,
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
        int iconHeight,
        Map<String, String> modeLabels,
        Map<String, Map<String, String>> modeTranslations
) {
    private static final String CONFIG_FILE = "config.yaml";
    private static final String DEFAULT_POPUP =
            "<strong>{item}</strong><br>{mode}: {price}<br>Stock: {stock}<br>Owner: {owner}";

    public boolean isWorldIgnored(String worldName) {
        return ignoredWorlds.contains(worldName.toLowerCase(Locale.ROOT));
    }

    public static ShopsSettings load(Path moduleDirectory, LocalizationBundle localization, Set<String> globalIgnoredWorlds)
            throws IOException, InvalidConfigurationException {
        return load(moduleDirectory, localization, globalIgnoredWorlds, null, null);
    }

    public static ShopsSettings load(Path moduleDirectory, LocalizationBundle localization, Set<String> globalIgnoredWorlds,
                                     @Nullable BackupManager backupManager, @Nullable Logger logger)
            throws IOException, InvalidConfigurationException {
        Files.createDirectories(moduleDirectory);
        var yaml = ManagedYamlConfig.builder(
                        moduleDirectory.resolve(CONFIG_FILE), ShopsSettings.class, "modules/shops/" + CONFIG_FILE)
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
        boolean showOutOfStock = yaml.getBoolean("show-out-of-stock", true);
        boolean hideUnlimited = yaml.getBoolean("hide-unlimited", false);

        String nameKey = yaml.getString("layer.name", "shops.layer.name");
        String layerName = resolveLocalized(yaml, "layer.name", "shops.layer.name", localization, "Player Shops");
        Map<String, String> layerTranslations = localization.translations(nameKey);
        boolean hidden = yaml.getBoolean("layer.hidden-by-default", false);
        int sorting = yaml.getInt("layer.sorting", 75);
        int renderOrder = yaml.getInt("layer.render-order", 85);

        String labelKey = yaml.getString("layer.marker-label", "shops.layer.marker-label");
        String markerLabel = resolveLocalized(yaml, "layer.marker-label", "shops.layer.marker-label", localization, "{item} · {price}");
        Map<String, String> labelTranslations = localization.translations(labelKey);

        String popupKey = yaml.getString("layer.popup", "shops.layer.popup");
        String popup = resolveLocalized(yaml, "layer.popup", "shops.layer.popup", localization, DEFAULT_POPUP);
        Map<String, String> popupTranslations = localization.translations(popupKey);

        double rawMinDist = yaml.getDouble("layer.distance.min", 0.0);
        double rawMaxDist = yaml.getDouble("layer.distance.max", 0.0);
        double minDist = Double.isFinite(rawMinDist) ? Math.max(0.0, rawMinDist) : 0.0;
        double maxDist = Double.isFinite(rawMaxDist) ? Math.max(0.0, rawMaxDist) : 0.0;
        String iconPath = normalizeIconPath(
                yaml.getString("layer.icon.path", "control-map/shops/shop.png"),
                "control-map/shops/shop.png");
        int anchorX = yaml.getInt("layer.icon.anchor-x", 12);
        int anchorY = yaml.getInt("layer.icon.anchor-y", 24);
        int width = Math.max(0, Math.min(512, yaml.getInt("layer.icon.width", 24)));
        int height = Math.max(0, Math.min(512, yaml.getInt("layer.icon.height", 24)));

        return new ShopsSettings(
                toolbarButton, Set.copyOf(ignoredWorlds), showOutOfStock, hideUnlimited,
                layerName, layerTranslations, hidden, sorting, renderOrder,
                markerLabel, labelTranslations, popup, popupTranslations,
                minDist, maxDist, iconPath, anchorX, anchorY, width, height,
                localization.section("shops.modes"),
                localization.sectionTranslations("shops.modes")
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
