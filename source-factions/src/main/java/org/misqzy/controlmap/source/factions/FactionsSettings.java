package org.misqzy.controlmap.source.factions;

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

public record FactionsSettings(
        boolean toolbarButton,
        List<Pattern> ignoredFactions,
        Set<String> ignoredWorlds,
        boolean showSafeZone,
        boolean showWarZone,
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
        int safeZoneRgb,
        int warZoneRgb,
        ColorRgba lineColor,
        int lineWidth,
        ColorRgba fillColor,
        String markerLabel,
        Map<String, String> markerLabelTranslations,
        String popup,
        Map<String, String> popupTranslations
) {
    public enum ColorSource { FACTION, FIXED }

    private static final String CONFIG_FILE = "config.yaml";
    private static final String DEFAULT_POPUP =
            "<strong>{tag}</strong>{{#description}}<br>{description}{{/description}}{{#leader}}<br>Leader: {leader}{{/leader}}{{#members}}<br>Members: {members} · Power: {power}/{power-max}{{/members}}<br>Claims: {chunks}";

    public boolean isFactionIgnored(String tag) {
        return WildcardMatcher.matchesAny(ignoredFactions, tag);
    }

    public boolean isWorldIgnored(String worldName) {
        return ignoredWorlds.contains(worldName.toLowerCase(Locale.ROOT));
    }

    public static FactionsSettings load(Path moduleDirectory, LocalizationBundle localization,
                                        Set<String> globalIgnoredWorlds)
            throws IOException, InvalidConfigurationException {
        return load(moduleDirectory, localization, globalIgnoredWorlds, null, null);
    }

    public static FactionsSettings load(Path moduleDirectory, LocalizationBundle localization,
                                        Set<String> globalIgnoredWorlds,
                                        @Nullable BackupManager backupManager, @Nullable Logger logger)
            throws IOException, InvalidConfigurationException {
        Files.createDirectories(moduleDirectory);
        var yaml = ManagedYamlConfig.builder(
                        moduleDirectory.resolve(CONFIG_FILE), FactionsSettings.class, "modules/factions/" + CONFIG_FILE)
                .currentVersion(1)
                .syncMissingDefaults(true)
                .backupManager(backupManager)
                .logger(logger)
                .load()
                .config();

        boolean toolbarButton = yaml.getBoolean("toolbar-button", true);
        List<Pattern> ignoredFactions = WildcardMatcher.compile(yaml.getStringList("ignored-factions"));
        var ignoredWorlds = new HashSet<String>();
        globalIgnoredWorlds.forEach(w -> ignoredWorlds.add(w.toLowerCase(Locale.ROOT)));
        yaml.getStringList("ignored-worlds").forEach(w -> {
            if (w != null && !w.isBlank()) {
                ignoredWorlds.add(w.strip().toLowerCase(Locale.ROOT));
            }
        });
        boolean showSafeZone = yaml.getBoolean("show-safezone", true);
        boolean showWarZone = yaml.getBoolean("show-warzone", true);
        int minChunks = Math.max(0, yaml.getInt("min-chunks", 0));

        String nameKey = yaml.getString("layer.name", "factions.layer.name");
        String layerName = resolveLocalized(yaml, "layer.name", "factions.layer.name", localization, "Factions");
        Map<String, String> layerTranslations = localization.translations(nameKey);
        boolean hidden = yaml.getBoolean("layer.hidden-by-default", false);
        int sorting = yaml.getInt("layer.sorting", 47);
        int renderOrder = yaml.getInt("layer.render-order", 14);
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

        ColorSource colorSource = yaml.getString("layer.style.color-source", "faction")
                .strip().equalsIgnoreCase("fixed") ? ColorSource.FIXED : ColorSource.FACTION;
        int safeZoneRgb = ColorUtil.parseHexRgb(yaml.getString("layer.style.safezone-color"), 0xF59E0B);
        int warZoneRgb = ColorUtil.parseHexRgb(yaml.getString("layer.style.warzone-color"), 0xDC2626);
        int lineRgb = ColorUtil.parseHexRgb(yaml.getString("layer.style.line.color"), 0xEF4444);
        float lineOpacity = clampOpacity(yaml.getDouble("layer.style.line.opacity", 1.0));
        int lineWidth = Math.max(0, Math.min(20, yaml.getInt("layer.style.line.width", 2)));
        int fillRgb = ColorUtil.parseHexRgb(yaml.getString("layer.style.fill.color"), 0xEF4444);
        float fillOpacity = clampOpacity(yaml.getDouble("layer.style.fill.opacity", 0.24));

        String labelKey = yaml.getString("layer.marker-label", "factions.layer.marker-label");
        String markerLabel = resolveLocalized(yaml, "layer.marker-label", "factions.layer.marker-label", localization, "{tag}");
        Map<String, String> labelTranslations = localization.translations(labelKey);

        String popupKey = yaml.getString("layer.popup", "factions.layer.popup");
        String popup = resolveLocalized(yaml, "layer.popup", "factions.layer.popup", localization, DEFAULT_POPUP);
        Map<String, String> popupTranslations = localization.translations(popupKey);

        return new FactionsSettings(
                toolbarButton, List.copyOf(ignoredFactions), Set.copyOf(ignoredWorlds),
                showSafeZone, showWarZone, minChunks,
                layerName, layerTranslations, hidden, sorting, renderOrder, depthTest,
                heightMode, yLevel, heightOffset, colorSource, safeZoneRgb, warZoneRgb,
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
