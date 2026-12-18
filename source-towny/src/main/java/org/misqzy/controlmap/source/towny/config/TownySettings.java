package org.misqzy.controlmap.source.towny.config;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;

import lombok.Builder;
import org.bukkit.configuration.InvalidConfigurationException;
import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.config.BackupManager;
import org.misqzy.controlmap.core.model.ColorRgba;
import org.misqzy.controlmap.core.model.HeightMode;
import org.misqzy.controlmap.core.module.LocalizationBundle;
import org.misqzy.controlmap.source.towny.model.TownyLayer;
import org.misqzy.controlmap.source.towny.model.TownySnapshot.SpawnType;

@Builder(toBuilder = true)
public record TownySettings(int residentListLimit, int minTownBlocks, int minResidents,
                            Set<String> ignoredTowns, boolean placeholderApiEnabled,
                            boolean siegeWarEnabled, boolean townyWarEnabled,
                            List<NameReplacement> townNameReplacements,
                            List<NameReplacement> nationNameReplacements,
                            Map<TownyLayer, Set<String>> plotTypes,
                            Map<TownyLayer, LayerStyle> layers,
                            boolean townsToolbarButton,
                            Map<TownyLayer, Map<String, String>> layerTranslations,
                            Map<SpawnType, PointStyle> spawnPoints,
                            Map<String, PointStyle> townLevelPoints,
                            Map<String, String> plotTypeLabels,
                            Map<String, Map<String, String>> plotTypeTranslations,
                            Map<String, String> townTypeLabels,
                            Map<String, Map<String, String>> townTypeTranslations,
                            Map<String, String> warStatusLabels,
                            Map<String, Map<String, String>> warStatusTranslations,
                            Map<String, String> booleanLabels,
                            Map<String, Map<String, String>> booleanTranslations) {
    public TownySettings {
        ignoredTowns = ignoredTowns == null ? Set.of() : Set.copyOf(ignoredTowns);
        townNameReplacements = townNameReplacements == null ? List.of() : List.copyOf(townNameReplacements);
        nationNameReplacements = nationNameReplacements == null ? List.of() : List.copyOf(nationNameReplacements);
        plotTypes = plotTypes == null ? Map.of() : Map.copyOf(plotTypes);
        layers = layers == null ? Map.of() : Map.copyOf(layers);
        layerTranslations = layerTranslations == null ? Map.of() : Map.copyOf(layerTranslations);
        spawnPoints = spawnPoints == null ? Map.of() : Map.copyOf(spawnPoints);
        townLevelPoints = townLevelPoints == null ? Map.of() : Map.copyOf(townLevelPoints);
        plotTypeLabels = plotTypeLabels == null ? Map.of() : Map.copyOf(plotTypeLabels);
        plotTypeTranslations = plotTypeTranslations == null ? Map.of() : Map.copyOf(plotTypeTranslations);
        townTypeLabels = townTypeLabels == null ? Map.of() : Map.copyOf(townTypeLabels);
        townTypeTranslations = townTypeTranslations == null ? Map.of() : Map.copyOf(townTypeTranslations);
        warStatusLabels = warStatusLabels == null ? Map.of() : Map.copyOf(warStatusLabels);
        warStatusTranslations = warStatusTranslations == null ? Map.of() : Map.copyOf(warStatusTranslations);
        booleanLabels = booleanLabels == null ? Map.of() : Map.copyOf(booleanLabels);
        booleanTranslations = booleanTranslations == null ? Map.of() : Map.copyOf(booleanTranslations);
    }

    public TownySettings(int residentListLimit, int minTownBlocks, int minResidents,
                         Set<String> ignoredTowns, boolean placeholderApiEnabled,
                         boolean siegeWarEnabled, boolean townyWarEnabled,
                         List<NameReplacement> townNameReplacements,
                         Map<TownyLayer, Set<String>> plotTypes,
                         Map<TownyLayer, LayerStyle> layers,
                         boolean townsToolbarButton,
                         Map<TownyLayer, Map<String, String>> layerTranslations,
                         Map<SpawnType, PointStyle> spawnPoints,
                         Map<String, PointStyle> townLevelPoints,
                         Map<String, String> plotTypeLabels,
                         Map<String, Map<String, String>> plotTypeTranslations) {
        this(residentListLimit, minTownBlocks, minResidents, ignoredTowns, placeholderApiEnabled,
                siegeWarEnabled, townyWarEnabled, townNameReplacements, townNameReplacements, plotTypes, layers,
                townsToolbarButton, layerTranslations, spawnPoints, townLevelPoints,
                plotTypeLabels, plotTypeTranslations, Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of());
    }

    public static TownySettings load(Path moduleDirectory, LocalizationBundle localization)
            throws IOException, InvalidConfigurationException {
        return TownySettingsLoader.load(moduleDirectory, localization, null, null);
    }

    public static TownySettings load(Path moduleDirectory, LocalizationBundle localization,
                                     @Nullable BackupManager backupManager, @Nullable Logger logger)
            throws IOException, InvalidConfigurationException {
        return TownySettingsLoader.load(moduleDirectory, localization, backupManager, logger);
    }

    public String formatTownName(String name) {
        return applyReplacements(name, townNameReplacements);
    }

    public String formatNationName(String name) {
        return applyReplacements(name, nationNameReplacements);
    }

    private static String applyReplacements(String name, List<NameReplacement> replacements) {
        for (NameReplacement rule : replacements) {
            name = name.replace(rule.from(), rule.to());
        }
        return name;
    }

    public TownySettings withoutLayerKind(TownyLayer.Kind kind) {
        if (layers.keySet().stream().noneMatch(layer -> layer.kind() == kind)) {
            return this;
        }
        return toBuilder()
                .plotTypes(filterByKind(plotTypes, kind, new HashMap<>()))
                .layers(filterByKind(layers, kind, new LinkedHashMap<>()))
                .layerTranslations(filterByKind(layerTranslations, kind, new HashMap<>()))
                .build();
    }

    private static <V> Map<TownyLayer, V> filterByKind(Map<TownyLayer, V> source,
                                                       TownyLayer.Kind excluded,
                                                       Map<TownyLayer, V> target) {
        source.forEach((layer, value) -> {
            if (layer.kind() != excluded) {
                target.put(layer, value);
            }
        });
        return Map.copyOf(target);
    }

    public enum ColorSource { FIXED, TOWN, NATION, OWNER }

    public record NameReplacement(String from, String to) {}

    public record PointStyle(String icon, int anchorX, int anchorY, int width, int height,
                             String label, Map<String, String> translations) {
        public PointStyle(String icon, int anchorX, int anchorY, String label, Map<String, String> translations) {
            this(icon, anchorX, anchorY, 0, 0, label, translations);
        }
    }

    public record LayerStyle(String name, boolean hidden, int sorting, int renderOrder, HeightMode heightMode,
                             float yLevel, float heightOffset, boolean depthTest, ColorRgba lineColor,
                             int lineWidth, ColorRgba fillColor, String label, String popup,
                             Map<String, String> popupTranslations, Map<String, String> labelTranslations,
                             ColorSource colorSource) {
        public LayerStyle(String name, boolean hidden, int sorting, int renderOrder, HeightMode heightMode,
                          float yLevel, float heightOffset, boolean depthTest, ColorRgba lineColor,
                          int lineWidth, ColorRgba fillColor, String label, String popup,
                          Map<String, String> popupTranslations, ColorSource colorSource) {
            this(name, hidden, sorting, renderOrder, heightMode, yLevel, heightOffset, depthTest, lineColor,
                    lineWidth, fillColor, label, popup, popupTranslations, Map.of(), colorSource);
        }
    }
}
