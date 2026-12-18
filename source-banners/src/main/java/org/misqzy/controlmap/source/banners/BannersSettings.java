package org.misqzy.controlmap.source.banners;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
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

public record BannersSettings(
        boolean toolbarButton,
        boolean bannersEnabled,
        boolean requireCustomBannerName,
        boolean signsEnabled,
        Set<String> signTags,
        int maxPerPlayer,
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
        String bannerIconPath,
        int bannerAnchorX,
        int bannerAnchorY,
        int bannerWidth,
        int bannerHeight,
        String signIconPath,
        int signAnchorX,
        int signAnchorY,
        int signWidth,
        int signHeight,
        Map<String, String> kindLabels,
        Map<String, Map<String, String>> kindTranslations,
        Map<String, String> colorLabels,
        Map<String, Map<String, String>> colorTranslations
) {
    private static final String CONFIG_FILE = "config.yaml";
    private static final String DEFAULT_POPUP =
            "<strong>{name}</strong>{{#description}}<br>{description}{{/description}}<br>{kind}{{#color}} · {color}{{/color}}{{#owner}}<br>Owner: {owner}{{/owner}}";

    public boolean isWorldIgnored(String worldName) {
        return ignoredWorlds.contains(worldName.toLowerCase(Locale.ROOT));
    }

    public boolean matchesSignTag(@NullableLine String firstLine) {
        if (firstLine == null || firstLine.isBlank()) {
            return false;
        }
        String normalized = firstLine.strip().toLowerCase(Locale.ROOT);
        return signTags.contains(normalized);
    }

    @interface NullableLine {}

    public static BannersSettings load(Path moduleDirectory, LocalizationBundle localization, Set<String> globalIgnoredWorlds)
            throws IOException, InvalidConfigurationException {
        return load(moduleDirectory, localization, globalIgnoredWorlds, null, null);
    }

    public static BannersSettings load(Path moduleDirectory, LocalizationBundle localization, Set<String> globalIgnoredWorlds,
                                       @Nullable BackupManager backupManager, @Nullable Logger logger)
            throws IOException, InvalidConfigurationException {
        Files.createDirectories(moduleDirectory);
        var yaml = ManagedYamlConfig.builder(
                        moduleDirectory.resolve(CONFIG_FILE), BannersSettings.class, "modules/banners/" + CONFIG_FILE)
                .currentVersion(1)
                .syncMissingDefaults(true)
                .backupManager(backupManager)
                .logger(logger)
                .load()
                .config();

        boolean toolbarButton = yaml.getBoolean("toolbar-button", true);
        boolean bannersEnabled = yaml.getBoolean("banners.enabled", true);
        boolean requireCustomBannerName = yaml.getBoolean("banners.require-custom-name", true);
        boolean signsEnabled = yaml.getBoolean("signs.enabled", true);
        Set<String> signTags = new HashSet<>();
        List<String> rawTags = yaml.getStringList("signs.tags");
        if (rawTags.isEmpty()) {
            signTags.add("[map]");
            signTags.add("[controlmap]");
        } else {
            for (String tag : rawTags) {
                if (tag != null && !tag.isBlank()) {
                    signTags.add(tag.strip().toLowerCase(Locale.ROOT));
                }
            }
        }
        int maxPerPlayer = yaml.getInt("max-per-player", 20);
        var ignoredWorlds = new HashSet<String>();
        globalIgnoredWorlds.forEach(w -> ignoredWorlds.add(w.toLowerCase(Locale.ROOT)));
        yaml.getStringList("ignored-worlds").forEach(w -> {
            if (w != null && !w.isBlank()) {
                ignoredWorlds.add(w.strip().toLowerCase(Locale.ROOT));
            }
        });

        String nameKey = yaml.getString("layer.name", "banners.layer.name");
        String layerName = resolveLocalized(yaml, "layer.name", "banners.layer.name", localization, "Map Banners");
        Map<String, String> layerTranslations = localization.translations(nameKey);
        boolean hidden = yaml.getBoolean("layer.hidden-by-default", false);
        int sorting = yaml.getInt("layer.sorting", 80);
        int renderOrder = yaml.getInt("layer.render-order", 90);

        String labelKey = yaml.getString("layer.marker-label", "banners.layer.marker-label");
        String markerLabel = resolveLocalized(yaml, "layer.marker-label", "banners.layer.marker-label", localization, "{name}");
        Map<String, String> labelTranslations = localization.translations(labelKey);

        String popupKey = yaml.getString("layer.popup", "banners.layer.popup");
        String popup = resolveLocalized(yaml, "layer.popup", "banners.layer.popup", localization, DEFAULT_POPUP);
        Map<String, String> popupTranslations = localization.translations(popupKey);

        double minDist = Math.max(0.0, yaml.getDouble("layer.distance.min", 0.0));
        double maxDist = Math.max(0.0, yaml.getDouble("layer.distance.max", 0.0));

        return new BannersSettings(
                toolbarButton, bannersEnabled, requireCustomBannerName, signsEnabled,
                Set.copyOf(signTags), maxPerPlayer, Set.copyOf(ignoredWorlds),
                layerName, layerTranslations, hidden, sorting, renderOrder,
                markerLabel, labelTranslations, popup, popupTranslations, minDist, maxDist,
                yaml.getString("layer.banner-icon.path", "control-map/banners/banner.png"),
                yaml.getInt("layer.banner-icon.anchor-x", 12),
                yaml.getInt("layer.banner-icon.anchor-y", 24),
                yaml.getInt("layer.banner-icon.width", 24),
                yaml.getInt("layer.banner-icon.height", 24),
                yaml.getString("layer.sign-icon.path", "control-map/banners/sign.png"),
                yaml.getInt("layer.sign-icon.anchor-x", 12),
                yaml.getInt("layer.sign-icon.anchor-y", 24),
                yaml.getInt("layer.sign-icon.width", 24),
                yaml.getInt("layer.sign-icon.height", 24),
                localization.section("banners.kinds"),
                localization.sectionTranslations("banners.kinds"),
                localization.section("banners.colors"),
                localization.sectionTranslations("banners.colors")
        );
    }

    private static String resolveLocalized(YamlConfiguration yaml, String path, String defaultKey,
                                           LocalizationBundle localization, String fallback) {
        String configured = yaml.getString(path, defaultKey);
        return localization.findText(configured).orElse(configured.equals(defaultKey) ? fallback : configured);
    }
}
