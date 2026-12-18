package org.misqzy.controlmap.source.lands;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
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
import org.misqzy.controlmap.core.model.ColorRgba;
import org.misqzy.controlmap.core.model.HeightMode;
import org.misqzy.controlmap.core.module.LocalizationBundle;
import org.misqzy.controlmap.core.util.ColorUtil;
import org.misqzy.controlmap.core.util.WildcardMatcher;

public record LandsSettings(
        boolean toolbarButton,
        List<Pattern> ignoredLands,
        Set<String> ignoredWorlds,
        int minChunks,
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
        String markerLabel,
        Map<String, String> markerLabelTranslations,
        String popup,
        Map<String, String> popupTranslations
) {
    public enum ColorSource { NATION, LAND, FIXED }

    private static final String CONFIG_FILE = "config.yaml";
    private static final String DEFAULT_POPUP =
            "<strong>{name}</strong>{{#nation}}<br>Nation: {nation}{{/nation}}<br>Owner: {owner}<br>Members: {members}<br>Chunks: {chunks}{{#balance}}<br>Bank: {balance}{{/balance}}";

    public boolean isLandIgnored(String name) {
        return WildcardMatcher.matchesAny(ignoredLands, name);
    }

    public boolean isWorldIgnored(String worldName) {
        return ignoredWorlds.contains(worldName.toLowerCase(Locale.ROOT));
    }

    public static LandsSettings load(Path moduleDirectory, LocalizationBundle localization,
                                     Set<String> globalIgnoredWorlds)
            throws IOException, InvalidConfigurationException {
        return load(moduleDirectory, localization, globalIgnoredWorlds, null, null);
    }

    public static LandsSettings load(Path moduleDirectory, LocalizationBundle localization,
                                     Set<String> globalIgnoredWorlds,
                                     @Nullable BackupManager backupManager, @Nullable Logger logger)
            throws IOException, InvalidConfigurationException {
        Files.createDirectories(moduleDirectory);
        var yaml = ManagedYamlConfig.builder(
                        moduleDirectory.resolve(CONFIG_FILE), LandsSettings.class, "modules/lands/" + CONFIG_FILE)
                .currentVersion(1)
                .syncMissingDefaults(true)
                .backupManager(backupManager)
                .logger(logger)
                .load()
                .config();

        boolean toolbarButton = yaml.getBoolean("toolbar-button", true);
        List<Pattern> ignoredLands = WildcardMatcher.compile(yaml.getStringList("ignored-lands"));
        var ignoredWorlds = new HashSet<String>();
        globalIgnoredWorlds.forEach(w -> ignoredWorlds.add(w.toLowerCase(Locale.ROOT)));
        yaml.getStringList("ignored-worlds").forEach(w -> {
            if (w != null && !w.isBlank()) {
                ignoredWorlds.add(w.strip().toLowerCase(Locale.ROOT));
            }
        });
        int minChunks = Math.max(0, yaml.getInt("min-chunks", 0));

        String nameKey = yaml.getString("layer.name", "lands.layer.name");
        String layerName = resolveLocalized(yaml, "layer.name", "lands.layer.name", localization, "Lands");
        Map<String, String> layerTranslations = localization.translations(nameKey);
        boolean hidden = yaml.getBoolean("layer.hidden-by-default", false);
        int sorting = yaml.getInt("layer.sorting", 45);
        int renderOrder = yaml.getInt("layer.render-order", 12);
        boolean depthTest = yaml.getBoolean("layer.depth-test", false);

        HeightMode heightMode = switch (yaml.getString("layer.height.mode", "spawn").strip().toLowerCase(Locale.ROOT)) {
            case "fixed" -> HeightMode.FIXED;
            case "extrude" -> HeightMode.EXTRUDE;
            default -> HeightMode.SPAWN;
        };
        double rawY = yaml.getDouble("layer.height.level", 64.0);
        double rawOffset = yaml.getDouble("layer.height.offset", 0.25);
        float yLevel = Double.isFinite(rawY) ? (float) rawY : 64.0f;
        float heightOffset = Double.isFinite(rawOffset) ? (float) rawOffset : 0.25f;

        ColorSource colorSource = switch (yaml.getString("layer.style.color-source", "nation").strip().toLowerCase(Locale.ROOT)) {
            case "land" -> ColorSource.LAND;
            case "fixed" -> ColorSource.FIXED;
            default -> ColorSource.NATION;
        };
        int lineRgb = ColorUtil.parseHexRgb(yaml.getString("layer.style.line.color"), 0x10B981);
        float lineOpacity = clampOpacity(yaml.getDouble("layer.style.line.opacity", 1.0));
        int lineWidth = Math.max(0, Math.min(20, yaml.getInt("layer.style.line.width", 2)));
        int fillRgb = ColorUtil.parseHexRgb(yaml.getString("layer.style.fill.color"), 0x10B981);
        float fillOpacity = clampOpacity(yaml.getDouble("layer.style.fill.opacity", 0.24));

        String labelKey = yaml.getString("layer.marker-label", "lands.layer.marker-label");
        String markerLabel = resolveLocalized(yaml, "layer.marker-label", "lands.layer.marker-label", localization, "{name}");
        Map<String, String> labelTranslations = localization.translations(labelKey);

        String popupKey = yaml.getString("layer.popup", "lands.layer.popup");
        String popup = resolveLocalized(yaml, "layer.popup", "lands.layer.popup", localization, DEFAULT_POPUP);
        Map<String, String> popupTranslations = localization.translations(popupKey);

        return new LandsSettings(
                toolbarButton, List.copyOf(ignoredLands), Set.copyOf(ignoredWorlds), minChunks,
                layerName, layerTranslations, hidden, sorting, renderOrder, depthTest,
                heightMode, yLevel, heightOffset, colorSource,
                new ColorRgba(lineRgb, lineOpacity), lineWidth,
                new ColorRgba(fillRgb, fillOpacity),
                markerLabel, labelTranslations, popup, popupTranslations
        );
    }

    private static float clampOpacity(double raw) {
        return Double.isFinite(raw) ? (float) Math.clamp(raw, 0.0, 1.0) : 1.0f;
    }

    private static String resolveLocalized(YamlConfiguration yaml, String path, String defaultKey,
                                           LocalizationBundle localization, String fallback) {
        String configured = yaml.getString(path, defaultKey);
        return localization.findText(configured).orElse(configured.equals(defaultKey) ? fallback : configured);
    }
}
