package org.misqzy.controlmap.source.griefprevention;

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

public record GriefPreventionSettings(
        boolean toolbarButton,
        Set<String> ignoredWorlds,
        boolean showAdminClaims,
        boolean showSubclaims,
        int minClaimArea,
        LayerStyle playerClaims,
        LayerStyle adminClaims
) {
    public enum ColorSource { OWNER, FIXED }

    public record LayerStyle(
            String name,
            Map<String, String> nameTranslations,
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
    ) {}

    private static final String CONFIG_FILE = "config.yaml";
    private static final String DEFAULT_PLAYER_POPUP =
            "<strong>{owner}</strong><br>Area: {area} ({width}×{length}){{#subclaims}}<br>Subclaims: {subclaims}{{/subclaims}}<br>World: {world}";
    private static final String DEFAULT_ADMIN_POPUP =
            "<strong>Admin Claim</strong><br>Area: {area} ({width}×{length}){{#subclaims}}<br>Subclaims: {subclaims}{{/subclaims}}<br>World: {world}";

    public boolean isWorldIgnored(String worldName) {
        return ignoredWorlds.contains(worldName.toLowerCase(Locale.ROOT));
    }

    public static GriefPreventionSettings load(Path moduleDirectory, LocalizationBundle localization,
                                               Set<String> globalIgnoredWorlds)
            throws IOException, InvalidConfigurationException {
        return load(moduleDirectory, localization, globalIgnoredWorlds, null, null);
    }

    public static GriefPreventionSettings load(Path moduleDirectory, LocalizationBundle localization,
                                               Set<String> globalIgnoredWorlds,
                                               @Nullable BackupManager backupManager, @Nullable Logger logger)
            throws IOException, InvalidConfigurationException {
        Files.createDirectories(moduleDirectory);
        var yaml = ManagedYamlConfig.builder(
                        moduleDirectory.resolve(CONFIG_FILE),
                        GriefPreventionSettings.class,
                        "modules/griefprevention/" + CONFIG_FILE)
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
        boolean showAdminClaims = yaml.getBoolean("show-admin-claims", true);
        boolean showSubclaims = yaml.getBoolean("show-subclaims", false);
        int minClaimArea = Math.max(0, yaml.getInt("min-claim-area", 0));

        LayerStyle playerClaims = readLayerStyle(yaml, "layers.claims", "griefprevention.layers.claims",
                localization, "Claims", "{owner}", DEFAULT_PLAYER_POPUP, 55, 15, ColorSource.OWNER, 0xF59E0B, 0.22);
        LayerStyle adminClaims = readLayerStyle(yaml, "layers.admin-claims", "griefprevention.layers.admin-claims",
                localization, "Admin Claims", "Admin Claim", DEFAULT_ADMIN_POPUP, 56, 16, ColorSource.FIXED, 0xEF4444, 0.25);

        return new GriefPreventionSettings(
                toolbarButton, Set.copyOf(ignoredWorlds),
                showAdminClaims, showSubclaims, minClaimArea,
                playerClaims, adminClaims
        );
    }

    private static LayerStyle readLayerStyle(YamlConfiguration yaml, String prefix, String locPrefix,
                                             LocalizationBundle localization, String defaultName,
                                             String defaultLabel, String defaultPopup,
                                             int defaultSorting, int defaultRenderOrder,
                                             ColorSource defaultColorSource, int defaultRgb, double defaultFillOpacity) {
        String nameKey = yaml.getString(prefix + ".name", locPrefix + ".name");
        String name = resolveLocalized(yaml, prefix + ".name", locPrefix + ".name", localization, defaultName);
        Map<String, String> nameTranslations = localization.translations(nameKey);
        boolean hidden = yaml.getBoolean(prefix + ".hidden-by-default", false);
        int sorting = yaml.getInt(prefix + ".sorting", defaultSorting);
        int renderOrder = yaml.getInt(prefix + ".render-order", defaultRenderOrder);
        boolean depthTest = yaml.getBoolean(prefix + ".depth-test", false);

        HeightMode heightMode = switch (yaml.getString(prefix + ".height.mode", "spawn").strip().toLowerCase(Locale.ROOT)) {
            case "fixed" -> HeightMode.FIXED;
            case "extrude" -> HeightMode.EXTRUDE;
            default -> HeightMode.SPAWN;
        };
        double rawY = yaml.getDouble(prefix + ".height.level", 64.0);
        double rawOffset = yaml.getDouble(prefix + ".height.offset", 0.25);
        float yLevel = Double.isFinite(rawY) ? (float) rawY : 64.0f;
        float heightOffset = Double.isFinite(rawOffset) ? (float) rawOffset : 0.25f;

        String rawColorSource = yaml.getString(prefix + ".style.color-source",
                defaultColorSource == ColorSource.OWNER ? "owner" : "fixed").strip().toLowerCase(Locale.ROOT);
        ColorSource colorSource = rawColorSource.equals("fixed") ? ColorSource.FIXED : ColorSource.OWNER;

        int lineRgb = ColorUtil.parseHexRgb(yaml.getString(prefix + ".style.line.color"), defaultRgb);
        float lineOpacity = clampOpacity(yaml.getDouble(prefix + ".style.line.opacity", 1.0));
        int lineWidth = Math.max(0, Math.min(20, yaml.getInt(prefix + ".style.line.width", 2)));
        int fillRgb = ColorUtil.parseHexRgb(yaml.getString(prefix + ".style.fill.color"), defaultRgb);
        float fillOpacity = clampOpacity(yaml.getDouble(prefix + ".style.fill.opacity", defaultFillOpacity));

        String labelKey = yaml.getString(prefix + ".marker-label", locPrefix + ".marker-label");
        String markerLabel = resolveLocalized(yaml, prefix + ".marker-label", locPrefix + ".marker-label",
                localization, defaultLabel);
        Map<String, String> labelTranslations = localization.translations(labelKey);

        String popupKey = yaml.getString(prefix + ".popup", locPrefix + ".popup");
        String popup = resolveLocalized(yaml, prefix + ".popup", locPrefix + ".popup",
                localization, defaultPopup);
        Map<String, String> popupTranslations = localization.translations(popupKey);

        return new LayerStyle(
                name, nameTranslations, hidden, sorting, renderOrder, depthTest,
                heightMode, yLevel, heightOffset, colorSource,
                new ColorRgba(lineRgb, lineOpacity), lineWidth,
                new ColorRgba(fillRgb, fillOpacity),
                markerLabel, labelTranslations, popup, popupTranslations
        );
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
