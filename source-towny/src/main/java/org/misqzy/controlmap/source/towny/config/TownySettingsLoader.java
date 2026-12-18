package org.misqzy.controlmap.source.towny.config;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;

import lombok.experimental.UtilityClass;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.config.BackupManager;
import org.misqzy.controlmap.core.config.ManagedYamlConfig;
import org.misqzy.controlmap.core.module.LocalizationBundle;
import org.misqzy.controlmap.source.towny.config.TownySettings.LayerStyle;
import org.misqzy.controlmap.source.towny.config.TownySettings.NameReplacement;
import org.misqzy.controlmap.source.towny.model.TownyLayer;

@UtilityClass
final class TownySettingsLoader {
    private static final int CONFIG_VERSION = 1;
    private static final int LAYERS_VERSION = 1;
    private static final String CONFIG_FILE = "config.yaml";
    private static final String LAYERS_FILE = "layers.yaml";
    private static final Set<String> PRESET_EXCLUDED_KEYS = Set.of("source", "types", "description.name");

    static TownySettings load(Path moduleDirectory, LocalizationBundle localization,
                              @Nullable BackupManager backupManager, @Nullable Logger logger)
            throws IOException, InvalidConfigurationException {
        Files.createDirectories(moduleDirectory);
        var general = ManagedYamlConfig.builder(
                        moduleDirectory.resolve(CONFIG_FILE), TownySettingsLoader.class, "modules/towny/" + CONFIG_FILE)
                .currentVersion(CONFIG_VERSION)
                .syncMissingDefaults(true)
                .backupManager(backupManager)
                .logger(logger)
                .load()
                .config();
        var layers = ManagedYamlConfig.builder(
                        moduleDirectory.resolve(LAYERS_FILE), TownySettingsLoader.class, "modules/towny/" + LAYERS_FILE)
                .currentVersion(LAYERS_VERSION)
                .syncMissingDefaults(true)
                .skipDefaultSyncPrefix("custom")
                .preserveExistingSectionPrefix("basic.towns.points.town-levels")
                .backupManager(backupManager)
                .logger(logger)
                .load()
                .config();

        Set<String> ignoredTowns = readStringList(general, "ignored-towns");
        int minTownBlocks = TownyYamlReader.integer(general, "min-town-blocks", -1);
        int minResidents = TownyYamlReader.integer(general, "min-residents", -1);
        boolean placeholderApi = TownyYamlReader.bool(general, "placeholderapi.enabled");
        boolean siegeWar = TownyYamlReader.bool(general, "siegewar.enabled");
        boolean townyWar = TownyYamlReader.bool(general, "towny-war.enabled");
        List<NameReplacement> townReplacements = readReplacements(general, "town-names.replacements");
        List<NameReplacement> nationReplacements = readReplacements(general, "nation-names.replacements");

        int residentLimit = TownyYamlReader.integer(layers, "resident-list-limit", 0);
        Map<TownyLayer, Set<String>> plotTypes = new HashMap<>();
        var enabledLayers = new LinkedHashMap<TownyLayer, String>();
        TownyLayer.BASIC.forEach(layer -> enabledLayers.put(layer, "basic." + layer.key()));
        loadCustomLayers(layers, enabledLayers, plotTypes);

        var styles = new LinkedHashMap<TownyLayer, LayerStyle>();
        var layerTranslations = new HashMap<TownyLayer, Map<String, String>>();
        enabledLayers.forEach((layer, path) -> {
            String popupMessagesPath = "layers." + messageKey(localization, layer, "popup");
            String labelMessagesPath = "layers." + messageKey(localization, layer, "marker-label");
            var popups = layers.contains(path + ".description.popup", true)
                    ? Map.<String, String>of() : localization.translations(popupMessagesPath + ".popup");
            var labelTranslations = layers.contains(path + ".description.marker-label", true)
                    ? Map.<String, String>of() : localization.translations(labelMessagesPath + ".marker-label");
            styles.put(layer, TownyLayerStyleReader.readStyle(
                    layers, localization, path, popupMessagesPath, labelMessagesPath, popups, labelTranslations));
            layerTranslations.put(layer, localization.translations(
                    TownyYamlReader.string(layers, path + ".description.name")));
        });

        boolean townsToolbarButton = TownyYamlReader.bool(layers, "basic.towns.map.toolbar-button");
        return new TownySettings(
                residentLimit,
                minTownBlocks,
                minResidents,
                ignoredTowns,
                placeholderApi,
                siegeWar,
                townyWar,
                townReplacements,
                nationReplacements,
                Map.copyOf(plotTypes),
                Map.copyOf(styles),
                townsToolbarButton,
                Map.copyOf(layerTranslations),
                TownyLayerStyleReader.pointStyles(layers, localization),
                TownyLayerStyleReader.townLevelPointStyles(layers, localization),
                localization.section("plot-types"),
                localization.sectionTranslations("plot-types"),
                localization.section("town-types"),
                localization.sectionTranslations("town-types"),
                localization.section("war-statuses"),
                localization.sectionTranslations("war-statuses"),
                localization.section("booleans"),
                localization.sectionTranslations("booleans")
        );
    }

    private static void loadCustomLayers(YamlConfiguration config, Map<TownyLayer, String> enabledLayers,
                                         Map<TownyLayer, Set<String>> plotTypes) {
        if (!config.contains("custom", true)) {
            return;
        }
        var custom = config.getConfigurationSection("custom");
        if (custom == null) {
            throw TownyYamlReader.invalid("custom", "a section of layer definitions");
        }
        for (String id : custom.getKeys(false)) {
            String path = "custom." + id;
            if (!config.contains(path, true)) {
                continue;
            }
            if (!id.matches("[a-z0-9][a-z0-9_-]*")
                    || TownyLayer.BASIC.stream().anyMatch(layer -> layer.key().equals(id))
                    || !config.isConfigurationSection(path)) {
                throw TownyYamlReader.invalid(path, "a custom layer with a unique lowercase identifier");
            }
            String source = config.contains(path + ".source")
                    ? TownyYamlReader.string(config, path + ".source") : "plot-types";
            var kind = switch (source) {
                case "plot-types" -> TownyLayer.Kind.PLOT_TYPES;
                case "owned-plots" -> TownyLayer.Kind.OWNED_PLOTS;
                case "for-sale" -> TownyLayer.Kind.FOR_SALE;
                case "at-war" -> TownyLayer.Kind.AT_WAR;
                case "ruined" -> TownyLayer.Kind.RUINED;
                case "neutral" -> TownyLayer.Kind.NEUTRAL;
                default -> throw TownyYamlReader.invalid(path + ".source",
                        "plot-types, owned-plots, for-sale, at-war, ruined or neutral");
            };
            var layer = new TownyLayer(id, kind);
            var defaults = config.getDefaults();
            var preset = defaults == null ? null : defaults.getConfigurationSection("custom." + presetKey(layer));
            if (preset != null) {
                preset.getValues(true).forEach((key, value) -> {
                    if (!(value instanceof ConfigurationSection)
                            && !PRESET_EXCLUDED_KEYS.contains(key)
                            && !config.contains(path + "." + key)) {
                        config.addDefault(path + "." + key, value);
                    }
                });
            }
            if (!config.contains(path + ".description.name")) {
                config.addDefault(path + ".description.name", id);
            }
            enabledLayers.put(layer, path);
            plotTypes.put(layer, readStringList(config, path + ".types"));
        }
    }

    private static String messageKey(LocalizationBundle localization, TownyLayer layer, String field) {
        String specific = "layers." + layer.key();
        if (localization.findText(specific + "." + field).isPresent()) {
            return layer.key();
        }
        return switch (layer.kind()) {
            case AT_WAR, RUINED, NEUTRAL -> TownyLayer.TOWNS.key();
            default -> presetKey(layer);
        };
    }

    private static String presetKey(TownyLayer layer) {
        return switch (layer.kind()) {
            case TOWNS, NATIONS -> layer.key();
            case OWNED_PLOTS -> TownyLayer.RESIDENTS.key();
            case PLOT_TYPES, FOR_SALE, AT_WAR, RUINED, NEUTRAL -> TownyLayer.TARGET_PLOTS.key();
        };
    }

    private static List<NameReplacement> readReplacements(ConfigurationSection config, String path) {
        var entries = config.getList(path);
        if (entries == null) {
            throw TownyYamlReader.invalid(path, "a list");
        }
        var replacements = new ArrayList<NameReplacement>();
        for (Object entry : entries) {
            if (!(entry instanceof Map<?, ?> rule) || !(rule.get("from") instanceof String from) || from.isEmpty()
                    || !(rule.get("to") instanceof String to)) {
                throw TownyYamlReader.invalid(path, "entries with a non-empty from and a string to");
            }
            replacements.add(new NameReplacement(from, to));
        }
        return List.copyOf(replacements);
    }

    private static Set<String> readStringList(ConfigurationSection config, String path) {
        var value = config.get(path);
        if (value != null && !(value instanceof List<?>)) {
            throw TownyYamlReader.invalid(path, "a list of strings");
        }
        var entries = value instanceof List<?> list ? list : List.of();
        var values = new HashSet<String>();
        for (Object entry : entries) {
            if (!(entry instanceof String text) || text.isBlank()) {
                throw TownyYamlReader.invalid(path, "a list of non-blank strings");
            }
            values.add(text.strip().toLowerCase(Locale.ROOT));
        }
        return Set.copyOf(values);
    }
}
