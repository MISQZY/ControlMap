package org.misqzy.controlmap.source.plotsquared;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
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

public record PlotSquaredSettings(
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
        String markerLabel,
        Map<String, String> markerLabelTranslations,
        String popup,
        Map<String, String> popupTranslations
) {
    public enum ColorSource { OWNER, PLOT, FIXED }

    private static final String CONFIG_FILE = "config.yaml";
    private static final String DEFAULT_POPUP =
            "<strong>{name}</strong><br>Plot: {plot-id}<br>Owner: {owner}{{#trusted}}<br>Trusted: {trusted}{{/trusted}}<br>World: {world}";

    public boolean isWorldIgnored(String worldName) {
        return ignoredWorlds.contains(worldName.toLowerCase(Locale.ROOT));
    }

    public static PlotSquaredSettings load(Path moduleDirectory, LocalizationBundle localization,
                                           Set<String> globalIgnoredWorlds)
            throws IOException, InvalidConfigurationException {
        return load(moduleDirectory, localization, globalIgnoredWorlds, null, null);
    }

    public static PlotSquaredSettings load(Path moduleDirectory, LocalizationBundle localization,
                                           Set<String> globalIgnoredWorlds,
                                           @Nullable BackupManager backupManager, @Nullable Logger logger)
            throws IOException, InvalidConfigurationException {
        Files.createDirectories(moduleDirectory);
        var yaml = ManagedYamlConfig.builder(
                        moduleDirectory.resolve(CONFIG_FILE),
                        PlotSquaredSettings.class,
                        "modules/plotsquared/" + CONFIG_FILE)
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

        String nameKey = yaml.getString("layer.name", "plotsquared.layer.name");
        String layerName = resolveLocalized(yaml, "layer.name", "plotsquared.layer.name", localization, "Plots");
        Map<String, String> layerTranslations = localization.translations(nameKey);
        boolean hidden = yaml.getBoolean("layer.hidden-by-default", false);
        int sorting = yaml.getInt("layer.sorting", 48);
        int renderOrder = yaml.getInt("layer.render-order", 15);
        boolean depthTest = yaml.getBoolean("layer.depth-test", false);

        HeightMode heightMode = switch (yaml.getString("layer.height.mode", "fixed").strip().toLowerCase(Locale.ROOT)) {
            case "spawn" -> HeightMode.SPAWN;
            case "extrude" -> HeightMode.EXTRUDE;
            default -> HeightMode.FIXED;
        };
        double rawY = yaml.getDouble("layer.height.level", 64.0);
        double rawOffset = yaml.getDouble("layer.height.offset", 0.25);
        float yLevel = Double.isFinite(rawY) ? (float) rawY : 64.0f;
        float heightOffset = Double.isFinite(rawOffset) ? (float) rawOffset : 0.25f;

        ColorSource colorSource = switch (yaml.getString("layer.style.color-source", "owner").strip().toLowerCase(Locale.ROOT)) {
            case "plot" -> ColorSource.PLOT;
            case "fixed" -> ColorSource.FIXED;
            default -> ColorSource.OWNER;
        };
        int lineRgb = ColorUtil.parseHexRgb(yaml.getString("layer.style.line.color"), 0x8B5CF6);
        float lineOpacity = clampOpacity(yaml.getDouble("layer.style.line.opacity", 1.0));
        int lineWidth = Math.max(0, Math.min(20, yaml.getInt("layer.style.line.width", 2)));
        int fillRgb = ColorUtil.parseHexRgb(yaml.getString("layer.style.fill.color"), 0x8B5CF6);
        float fillOpacity = clampOpacity(yaml.getDouble("layer.style.fill.opacity", 0.22));

        String labelKey = yaml.getString("layer.marker-label", "plotsquared.layer.marker-label");
        String markerLabel = resolveLocalized(yaml, "layer.marker-label", "plotsquared.layer.marker-label", localization, "{name}");
        Map<String, String> labelTranslations = localization.translations(labelKey);

        String popupKey = yaml.getString("layer.popup", "plotsquared.layer.popup");
        String popup = resolveLocalized(yaml, "layer.popup", "plotsquared.layer.popup", localization, DEFAULT_POPUP);
        Map<String, String> popupTranslations = localization.translations(popupKey);

        return new PlotSquaredSettings(
                toolbarButton, Set.copyOf(ignoredWorlds), memberListLimit,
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
