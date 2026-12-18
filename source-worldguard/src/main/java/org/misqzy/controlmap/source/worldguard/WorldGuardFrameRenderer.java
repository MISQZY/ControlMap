package org.misqzy.controlmap.source.worldguard;

import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.geometry.Footprint;
import org.misqzy.controlmap.core.model.AreaMarkerData;
import org.misqzy.controlmap.core.model.ColorRgba;
import org.misqzy.controlmap.core.model.HeightMode;
import org.misqzy.controlmap.core.model.IconSpec;
import org.misqzy.controlmap.core.model.LayerDescriptor;
import org.misqzy.controlmap.core.model.PointMarkerData;
import org.misqzy.controlmap.core.model.ReferencePoint;
import org.misqzy.controlmap.core.model.RenderedLayer;
import org.misqzy.controlmap.core.model.WorldRef;
import org.misqzy.controlmap.core.util.ColorUtil;
import org.misqzy.controlmap.core.util.PopupTemplateRenderer;
import org.misqzy.controlmap.source.worldguard.WorldGuardSettings.CenterIconConfig;
import org.misqzy.controlmap.source.worldguard.WorldGuardSettings.ColorSource;
import org.misqzy.controlmap.source.worldguard.WorldGuardSettings.LayerConfig;

public final class WorldGuardFrameRenderer {
    public static final String SOURCE_ID = "worldguard";

    private final WorldGuardSettings settings;
    private final PopupTemplateRenderer templates = new PopupTemplateRenderer();
    private final Map<String, LayerDescriptor> descriptors;
    private final List<LayerDescriptor> orderedDescriptors;
    private final Map<String, IconSpec> declaredIcons;
    private final Set<String> availableLocales;
    private List<WorldGuardRegionSnapshot> previousRegions = List.of();
    private Map<WorldRef, Map<String, RenderedLayer>> previousResult = Map.of();

    public WorldGuardFrameRenderer(WorldGuardSettings settings) {
        this.settings = settings;
        var sorted = settings.layers().values().stream()
                .sorted(Comparator.comparingInt(LayerConfig::sorting).thenComparing(LayerConfig::key))
                .toList();
        var map = new LinkedHashMap<String, LayerDescriptor>();
        var icons = new LinkedHashMap<String, IconSpec>();
        for (LayerConfig cfg : sorted) {
            map.put(cfg.key(), new LayerDescriptor(
                    cfg.layerId(),
                    SOURCE_ID,
                    "worldguard",
                    cfg.name(),
                    cfg.hidden(),
                    cfg.sorting(),
                    cfg.renderOrder(),
                    cfg.nameTranslations()
            ));
            if (cfg.centerIcon() != null) {
                String iconKey = centerIconKey(cfg.key());
                CenterIconConfig ci = cfg.centerIcon();
                icons.put(iconKey, new IconSpec(iconKey, ci.iconPath(), ci.anchorX(), ci.anchorY(), ci.width(), ci.height()));
            }
        }
        this.descriptors = Map.copyOf(map);
        this.orderedDescriptors = List.copyOf(map.values());
        this.declaredIcons = Map.copyOf(icons);
        this.availableLocales = computeAvailableLocales(settings);
    }

    public List<LayerDescriptor> declaredLayers() {
        return orderedDescriptors;
    }

    public Map<String, IconSpec> declaredIcons() {
        return declaredIcons;
    }

    public Map<WorldRef, Map<String, RenderedLayer>> render(List<WorldGuardRegionSnapshot> regions) {
        if (regions.equals(previousRegions)) {
            return previousResult;
        }
        Map<WorldRef, Map<String, Map<String, AreaMarkerData>>> groupedAreas = new HashMap<>();
        Map<WorldRef, Map<String, Map<String, PointMarkerData>>> groupedPoints = new HashMap<>();
        for (WorldGuardRegionSnapshot region : regions) {
            if (region.isHiddenByFlag()) {
                continue;
            }
            Map<String, String> values = null;
            for (LayerConfig cfg : settings.layers().values()) {
                if (!cfg.matches(region)) {
                    continue;
                }
                if (values == null) {
                    values = buildValues(region, null);
                }
                AreaMarkerData area = toAreaMarker(cfg, region, values);
                groupedAreas.computeIfAbsent(region.world(), ignored -> new LinkedHashMap<>())
                        .computeIfAbsent(cfg.key(), ignored -> new LinkedHashMap<>())
                        .put(area.id(), area);
                if (cfg.centerIcon() != null) {
                    PointMarkerData point = toCenterPoint(cfg, cfg.centerIcon(), region, values);
                    groupedPoints.computeIfAbsent(region.world(), ignored -> new LinkedHashMap<>())
                            .computeIfAbsent(cfg.key(), ignored -> new LinkedHashMap<>())
                            .put(point.id(), point);
                }
            }
        }
        Map<WorldRef, Map<String, RenderedLayer>> result = new HashMap<>();
        groupedAreas.forEach((world, byLayer) -> {
            var layers = new LinkedHashMap<String, RenderedLayer>();
            var pointsByLayer = groupedPoints.getOrDefault(world, Map.of());
            byLayer.forEach((layerKey, areas) -> {
                LayerDescriptor descriptor = descriptors.get(layerKey);
                if (descriptor != null) {
                    layers.put(descriptor.id(), new RenderedLayer(descriptor, areas,
                            pointsByLayer.getOrDefault(layerKey, Map.of())));
                }
            });
            result.put(world, Map.copyOf(layers));
        });
        previousRegions = List.copyOf(regions);
        previousResult = Map.copyOf(result);
        return previousResult;
    }

    private AreaMarkerData toAreaMarker(LayerConfig cfg, WorldGuardRegionSnapshot region, Map<String, String> values) {
        String labelOverride = region.labelOverride();
        String label = labelOverride != null ? labelOverride : templates.expand(cfg.markerLabel(), values, false);
        String detail = templates.expand(cfg.popup(), values, true);
        String multiLocale = templates.multiLocaleDetail(
                cfg.popup(), cfg.popupTranslations(),
                labelOverride != null ? "" : cfg.markerLabel(),
                labelOverride != null ? Map.of() : cfg.markerLabelTranslations(),
                label,
                values,
                availableLocales,
                locale -> buildValues(region, locale)
        );
        ColorRgba lineOverride = region.colorOverride(cfg.lineColor().opacity());
        ColorRgba fillOverride = region.colorOverride(cfg.fillColor().opacity());
        Integer rgb = lineOverride != null ? null : resolveRgb(cfg.colorSource(), region);
        ColorRgba line = lineOverride != null ? lineOverride
                : new ColorRgba(rgb == null ? cfg.lineColor().rgb() : rgb, cfg.lineColor().opacity());
        ColorRgba fill = fillOverride != null ? fillOverride
                : new ColorRgba(rgb == null ? cfg.fillColor().rgb() : rgb, cfg.fillColor().opacity());

        float yLevel = cfg.heightMode() == HeightMode.EXTRUDE ? (float) region.minY() : cfg.yLevel();
        float heightOffset = cfg.heightMode() == HeightMode.EXTRUDE
                ? (float) Math.max(1, (region.maxY() + 1) - region.minY())
                : cfg.heightOffset();

        List<ReferencePoint> refs = List.of(centerReference(region.footprint(), region.maxY() + 1.0));
        return new AreaMarkerData(
                region.id(),
                label,
                detail,
                multiLocale,
                List.of(region.footprint()),
                line,
                cfg.lineWidth(),
                fill,
                cfg.heightMode(),
                yLevel,
                heightOffset,
                cfg.depthTest(),
                true,
                refs
        );
    }

    private PointMarkerData toCenterPoint(LayerConfig cfg, CenterIconConfig iconCfg,
                                          WorldGuardRegionSnapshot region, Map<String, String> values) {
        String iconKey = centerIconKey(cfg.key());
        IconSpec spec = new IconSpec(iconKey, iconCfg.iconPath(), iconCfg.anchorX(), iconCfg.anchorY(),
                iconCfg.width(), iconCfg.height());
        String labelOverride = region.labelOverride();
        String label = labelOverride != null ? labelOverride : templates.expand(iconCfg.label(), values, false);
        String detail = templates.expand(cfg.popup(), values, true);
        String multiLocale = templates.multiLocaleDetail(
                cfg.popup(), cfg.popupTranslations(),
                labelOverride != null ? "" : iconCfg.label(),
                labelOverride != null ? Map.of() : iconCfg.labelTranslations(),
                label,
                values,
                availableLocales,
                locale -> buildValues(region, locale)
        );
        double y = switch (cfg.heightMode()) {
            case EXTRUDE -> (region.minY() + region.maxY() + 1.0) * 0.5;
            case SPAWN -> region.maxY() + 1.0 + cfg.heightOffset();
            case FIXED -> cfg.yLevel() + cfg.heightOffset();
        };
        ReferencePoint center = centerReference(region.footprint(), y);
        String pointId = region.id() + "." + iconKey + ".0";
        return new PointMarkerData(pointId, center.x(), center.y(), center.z(), spec,
                label, detail, multiLocale, 0.0, 0.0, false);
    }

    static String centerIconKey(String layerKey) {
        return "wg-" + layerKey + "-center";
    }

    private static ReferencePoint centerReference(Footprint footprint, double y) {
        if (footprint.outline().isEmpty()) {
            return new ReferencePoint(0.0, y, 0.0);
        }
        double minX = Double.POSITIVE_INFINITY, maxX = Double.NEGATIVE_INFINITY;
        double minZ = Double.POSITIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
        for (Footprint.Point p : footprint.outline()) {
            minX = Math.min(minX, p.x());
            maxX = Math.max(maxX, p.x());
            minZ = Math.min(minZ, p.z());
            maxZ = Math.max(maxZ, p.z());
        }
        return new ReferencePoint((minX + maxX) / 2.0, y, (minZ + maxZ) / 2.0);
    }

    private static @Nullable Integer resolveRgb(ColorSource source, WorldGuardRegionSnapshot region) {
        return switch (source) {
            case FIXED -> null;
            case REGION -> ColorUtil.ownerColor(region.id());
            case OWNER -> region.owners().isEmpty() ? null : ColorUtil.ownerColor(region.owners().getFirst());
        };
    }

    private static Set<String> computeAvailableLocales(WorldGuardSettings settings) {
        var locales = new TreeSet<String>();
        locales.addAll(settings.flagNameTranslations().keySet());
        locales.addAll(settings.flagValueTranslations().keySet());
        locales.addAll(settings.regionTypeTranslations().keySet());
        return Set.copyOf(locales);
    }

    private Map<String, String> buildValues(WorldGuardRegionSnapshot region, @Nullable String locale) {
        Map<String, String> flagNames = locale == null
                ? settings.flagNameLabels()
                : settings.flagNameTranslations().getOrDefault(locale, settings.flagNameLabels());
        Map<String, String> flagValues = locale == null
                ? settings.flagValueLabels()
                : settings.flagValueTranslations().getOrDefault(locale, settings.flagValueLabels());
        Map<String, String> regionTypes = locale == null
                ? settings.regionTypeLabels()
                : settings.regionTypeTranslations().getOrDefault(locale, settings.regionTypeLabels());

        String flagsText = region.flags().entrySet().stream()
                .filter(entry -> !settings.isFlagHidden(entry.getKey()))
                .map(entry -> formatFlag(entry.getKey(), entry.getValue(), flagNames, flagValues))
                .collect(Collectors.joining(", "));

        String rawType = region.type().toLowerCase(Locale.ROOT);
        String localizedType = regionTypes.getOrDefault(rawType, region.type());
        String displayName = region.labelOverride() != null ? region.labelOverride() : region.id();
        return Map.ofEntries(
                Map.entry("id", region.id()),
                Map.entry("region", displayName),
                Map.entry("name", displayName),
                Map.entry("world", region.world().name()),
                Map.entry("type", localizedType),
                Map.entry("owners", String.join(", ", region.owners())),
                Map.entry("members", String.join(", ", region.members())),
                Map.entry("priority", Integer.toString(region.priority())),
                Map.entry("min-y", Integer.toString(region.minY())),
                Map.entry("max-y", Integer.toString(region.maxY())),
                Map.entry("flags", flagsText)
        );
    }

    private static String formatFlag(String rawKey, String rawValue,
                                     Map<String, String> flagNames, Map<String, String> flagValues) {
        String keyLower = rawKey.toLowerCase(Locale.ROOT);
        String valLower = rawValue.strip().toLowerCase(Locale.ROOT);
        String label = flagNames.getOrDefault(keyLower, rawKey);
        String value = flagValues.getOrDefault(valLower, rawValue);
        return label + ": " + value;
    }
}
