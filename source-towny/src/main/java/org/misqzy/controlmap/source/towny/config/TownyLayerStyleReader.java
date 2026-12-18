package org.misqzy.controlmap.source.towny.config;

import java.net.URI;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import lombok.experimental.UtilityClass;
import org.bukkit.configuration.ConfigurationSection;
import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.model.ColorRgba;
import org.misqzy.controlmap.core.model.HeightMode;
import org.misqzy.controlmap.core.module.LocalizationBundle;
import org.misqzy.controlmap.core.util.ColorUtil;
import org.misqzy.controlmap.source.towny.config.TownySettings.ColorSource;
import org.misqzy.controlmap.source.towny.config.TownySettings.LayerStyle;
import org.misqzy.controlmap.source.towny.config.TownySettings.PointStyle;
import org.misqzy.controlmap.source.towny.model.TownLevelMatcher;
import org.misqzy.controlmap.source.towny.model.TownyLayer;
import org.misqzy.controlmap.source.towny.model.TownySnapshot.SpawnType;

@UtilityClass
final class TownyLayerStyleReader {
    static Map<SpawnType, PointStyle> pointStyles(ConfigurationSection config, LocalizationBundle localization) {
        var points = new EnumMap<SpawnType, PointStyle>(SpawnType.class);
        for (SpawnType type : SpawnType.values()) {
            String layer = type == SpawnType.NATION ? TownyLayer.NATIONS.key() : TownyLayer.TOWNS.key();
            String path = "basic." + layer + ".points." + type.key();
            PointStyle style = readPointStyle(config, path, pointLabelKey(type), localization, null);
            if (style != null) {
                points.put(type, style);
            }
        }
        return Map.copyOf(points);
    }

    static Map<String, PointStyle> townLevelPointStyles(ConfigurationSection config, LocalizationBundle localization) {
        String basePath = "basic.towns.points.town-levels";
        ConfigurationSection section = config.getConfigurationSection(basePath);
        if (section == null) {
            return Map.of();
        }
        String fallbackLabelKey = pointLabelKey(SpawnType.TOWN);
        boolean userDefinedLevels = config.contains(basePath, true);
        Map<String, PointStyle> levels = new LinkedHashMap<>();
        for (String rawKey : section.getKeys(false)) {
            String path = basePath + "." + rawKey;
            if (userDefinedLevels && !config.contains(path, true)) {
                continue;
            }
            if (!config.isConfigurationSection(path)) {
                continue;
            }
            String normalized = TownLevelMatcher.normalizeKey(rawKey);
            if (normalized.isEmpty()) {
                continue;
            }
            String specificLabelKey = "points.town-level." + normalized + ".label";
            PointStyle style = readPointStyle(config, path, specificLabelKey, localization, fallbackLabelKey);
            if (style != null) {
                levels.put(rawKey.strip().toLowerCase(Locale.ROOT), style);
                levels.putIfAbsent(normalized, style);
            }
        }
        return Map.copyOf(levels);
    }

    private static @Nullable PointStyle readPointStyle(ConfigurationSection config, String path, String labelKey,
                                                       LocalizationBundle localization, @Nullable String fallbackLabelKey) {
        if (!config.contains(path + ".icon")) {
            return null;
        }
        String icon = TownyYamlReader.string(config, path + ".icon").strip();
        if (icon.isEmpty()) {
            return null;
        }
        if (!relativeIconPath(icon)) {
            throw TownyYamlReader.invalid(path + ".icon", "a relative icon path without '..' or URL schemes");
        }
        int width = config.contains(path + ".width", true) ? TownyYamlReader.integer(config, path + ".width", 1) : 0;
        int height = config.contains(path + ".height", true) ? TownyYamlReader.integer(config, path + ".height", 1) : 0;
        int anchorX = config.contains(path + ".anchor-x") ? TownyYamlReader.integer(config, path + ".anchor-x", 0) : 16;
        int anchorY = config.contains(path + ".anchor-y") ? TownyYamlReader.integer(config, path + ".anchor-y", 0) : 29;

        String label;
        Map<String, String> translations;
        if (config.contains(path + ".label", true)) {
            label = TownyYamlReader.string(config, path + ".label");
            translations = Map.of();
        } else if (localization.findText(labelKey).isPresent()) {
            label = localization.text(labelKey, "{town}");
            translations = localization.translations(labelKey);
        } else if (fallbackLabelKey != null) {
            label = localization.text(fallbackLabelKey, "{town}");
            translations = localization.translations(fallbackLabelKey);
        } else {
            label = localization.text(labelKey, "{town}");
            translations = localization.translations(labelKey);
        }

        return new PointStyle(icon, anchorX, anchorY, width, height, label, translations);
    }

    static String pointLabelKey(SpawnType type) {
        return "points." + type.key() + ".label";
    }

    static LayerStyle readStyle(ConfigurationSection config, LocalizationBundle localization, String path,
                                String popupMessagesPath, String labelMessagesPath,
                                Map<String, String> popupTranslations, Map<String, String> labelTranslations) {
        String map = path + ".map";
        String height = map + ".height";
        String style = path + ".style";
        String description = path + ".description";
        return new LayerStyle(
                translatedName(config, localization, description + ".name"),
                TownyYamlReader.bool(config, map + ".hidden-by-default"),
                TownyYamlReader.integer(config, map + ".sorting", Integer.MIN_VALUE),
                TownyYamlReader.integer(config, map + ".render-order", Integer.MIN_VALUE),
                heightMode(config, height + ".mode"),
                TownyYamlReader.finiteFloat(config, height + ".level"),
                TownyYamlReader.finiteFloat(config, height + ".offset"),
                TownyYamlReader.bool(config, map + ".depth-test"),
                color(config, style + ".line"),
                TownyYamlReader.integer(config, style + ".line.width", 0),
                color(config, style + ".fill"),
                text(config, localization, description, labelMessagesPath, "marker-label"),
                text(config, localization, description, popupMessagesPath, "popup"),
                popupTranslations,
                labelTranslations,
                colorSource(config, style + ".color-source")
        );
    }

    private static boolean relativeIconPath(String value) {
        try {
            URI uri = URI.create(value);
            String path = uri.getPath();
            return !uri.isAbsolute() && uri.getRawAuthority() == null && path != null && !path.isBlank()
                    && !path.startsWith("/") && !path.contains("\\") && !Arrays.asList(path.split("/")).contains("..");
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    private static String translatedName(ConfigurationSection config, LocalizationBundle localization, String path) {
        String key = TownyYamlReader.string(config, path);
        return localization.findText(key).orElse(key);
    }

    private static String text(ConfigurationSection layers, LocalizationBundle localization, String path,
                               String messagesPath, String field) {
        String key = path + "." + field;
        return layers.contains(key, true)
                ? TownyYamlReader.string(layers, key)
                : localization.text(messagesPath + "." + field, "");
    }

    private static ColorSource colorSource(ConfigurationSection config, String path) {
        return switch (TownyYamlReader.string(config, path)) {
            case "fixed" -> ColorSource.FIXED;
            case "town" -> ColorSource.TOWN;
            case "nation" -> ColorSource.NATION;
            case "owner" -> ColorSource.OWNER;
            default -> throw TownyYamlReader.invalid(path, "fixed, town, nation or owner");
        };
    }

    private static HeightMode heightMode(ConfigurationSection config, String path) {
        return switch (TownyYamlReader.string(config, path)) {
            case "spawn" -> HeightMode.SPAWN;
            case "fixed" -> HeightMode.FIXED;
            case "extrude" -> HeightMode.EXTRUDE;
            default -> throw TownyYamlReader.invalid(path, "spawn, fixed or extrude");
        };
    }

    private static ColorRgba color(ConfigurationSection config, String path) {
        String colorPath = path + ".color";
        String value = TownyYamlReader.string(config, colorPath);
        double embedded = ColorUtil.embeddedOpacity(value)
                .orElseThrow(() -> TownyYamlReader.invalid(colorPath, "a color in #RRGGBB or #RRGGBBAA format"));
        String opacityPath = path + ".opacity";
        int rgb = Integer.parseInt(value.substring(1, 7), 16);
        Object opacityValue = config.get(opacityPath);
        if (opacityValue == null) {
            return new ColorRgba(rgb, TownyYamlReader.round(embedded));
        }
        if (!(opacityValue instanceof Number number)
                || !(number.doubleValue() >= 0.0 && number.doubleValue() <= 1.0)) {
            throw TownyYamlReader.invalid(opacityPath, "a number from 0 to 1");
        }
        return new ColorRgba(rgb, TownyYamlReader.round(number.doubleValue()));
    }
}
