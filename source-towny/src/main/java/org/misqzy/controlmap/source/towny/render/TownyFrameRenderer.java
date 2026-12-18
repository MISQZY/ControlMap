package org.misqzy.controlmap.source.towny.render;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.model.AreaMarkerData;
import org.misqzy.controlmap.core.model.ColorRgba;
import org.misqzy.controlmap.core.model.IconSpec;
import org.misqzy.controlmap.core.model.LayerDescriptor;
import org.misqzy.controlmap.core.model.PointMarkerData;
import org.misqzy.controlmap.core.model.ReferencePoint;
import org.misqzy.controlmap.core.model.RenderedLayer;
import org.misqzy.controlmap.core.model.WorldRef;
import org.misqzy.controlmap.core.util.ColorUtil;
import org.misqzy.controlmap.core.util.PopupTemplateRenderer;
import org.misqzy.controlmap.source.towny.config.TownySettings;
import org.misqzy.controlmap.source.towny.config.TownySettings.LayerStyle;
import org.misqzy.controlmap.source.towny.config.TownySettings.PointStyle;
import org.misqzy.controlmap.source.towny.model.TownLevelMatcher;
import org.misqzy.controlmap.source.towny.model.TownyLayer;
import org.misqzy.controlmap.source.towny.model.TownyProjection;
import org.misqzy.controlmap.source.towny.model.TownyProjection.Area;
import org.misqzy.controlmap.source.towny.model.TownySnapshot;
import org.misqzy.controlmap.source.towny.model.TownySnapshot.Spawn;
import org.misqzy.controlmap.source.towny.model.TownySnapshot.SpawnType;

/**
 * Projects {@link TownySnapshot} into map-agnostic {@link RenderedLayer}s with incremental caching.
 */
public final class TownyFrameRenderer {
    public static final String SOURCE_ID = "towny";

    private final TownySettings settings;
    private final TownyProjection projection;
    private final PopupTemplateRenderer templates;
    private final Map<TownyLayer, LayerDescriptor> descriptors;
    private final List<LayerDescriptor> orderedDescriptors;
    private final Map<String, IconSpec> declaredIcons;
    private final Set<String> availableLocales;
    private Map<WorldRef, RenderedWorldCache> previousWorlds = Map.of();
    private Map<WorldRef, List<Area>> previousAreas = Map.of();
    private Map<WorldRef, Map<String, RenderedLayer>> previousResult = Map.of();

    public TownyFrameRenderer(TownySettings settings) {
        this.settings = settings;
        this.projection = new TownyProjection(settings.layers().keySet(), settings.plotTypes());
        this.templates = new PopupTemplateRenderer(settings.plotTypeTranslations());

        var sorted = settings.layers().keySet().stream()
                .sorted(Comparator.comparing((TownyLayer layer) -> !layer.basic())
                        .thenComparingInt(layer -> settings.layers().get(layer).sorting())
                        .thenComparing(TownyLayer::key))
                .toList();
        var descriptorMap = new LinkedHashMap<TownyLayer, LayerDescriptor>();
        var ordered = new ArrayList<LayerDescriptor>(sorted.size());
        for (TownyLayer layer : sorted) {
            LayerStyle style = settings.layers().get(layer);
            var descriptor = new LayerDescriptor(
                    layer.layerId(),
                    SOURCE_ID,
                    layer.basic() ? "basic" : "custom",
                    style.name(),
                    style.hidden(),
                    style.sorting(),
                    style.renderOrder(),
                    settings.layerTranslations().getOrDefault(layer, Map.of())
            );
            descriptorMap.put(layer, descriptor);
            ordered.add(descriptor);
        }
        this.descriptors = Map.copyOf(descriptorMap);
        this.orderedDescriptors = List.copyOf(ordered);
        this.declaredIcons = collectDeclaredIcons(settings);
        this.availableLocales = computeAvailableLocales(settings);
    }

    public List<LayerDescriptor> declaredLayers() {
        return orderedDescriptors;
    }

    public Map<String, IconSpec> declaredIcons() {
        return declaredIcons;
    }

    public Map<WorldRef, Map<String, RenderedLayer>> render(TownySnapshot snapshot) {
        var projected = projection.project(snapshot);
        if (projected == previousAreas) {
            return previousResult;
        }
        Map<WorldRef, RenderedWorldCache> nextWorlds = new HashMap<>();
        Map<WorldRef, Map<String, RenderedLayer>> result = new HashMap<>();
        projected.forEach((world, areas) -> {
            RenderedWorldCache cached = previousWorlds.get(world);
            if (cached == null || !cached.areas().equals(areas)) {
                cached = renderWorld(areas, cached);
            }
            nextWorlds.put(world, cached);
            result.put(world, cached.layersById());
        });
        previousWorlds = Map.copyOf(nextWorlds);
        previousAreas = projected;
        previousResult = Map.copyOf(result);
        return previousResult;
    }

    private RenderedWorldCache renderWorld(List<Area> areas, @Nullable RenderedWorldCache previousWorld) {
        Map<TownyLayer, List<Area>> byLayer = new HashMap<>();
        for (Area area : areas) {
            byLayer.computeIfAbsent(area.layer(), ignored -> new ArrayList<>()).add(area);
        }
        var layerCaches = new HashMap<TownyLayer, RenderedLayerCache>();
        var layersById = new HashMap<String, RenderedLayer>();
        for (var entry : byLayer.entrySet()) {
            TownyLayer layer = entry.getKey();
            List<Area> layerAreas = entry.getValue();
            var previousLayer = previousWorld == null ? null : previousWorld.layers().get(layer);
            var rendered = previousLayer != null && previousLayer.areas().equals(layerAreas)
                    ? previousLayer
                    : renderLayer(layer, layerAreas, previousLayer);
            layerCaches.put(layer, rendered);
            layersById.put(layer.layerId(), rendered.renderedLayer());
        }
        return new RenderedWorldCache(areas, Map.copyOf(layerCaches), Map.copyOf(layersById));
    }

    private RenderedLayerCache renderLayer(TownyLayer layer, List<Area> areas,
                                           @Nullable RenderedLayerCache previousLayer) {
        LayerStyle style = settings.layers().get(layer);
        LayerDescriptor descriptor = descriptors.get(layer);
        var renderedAreas = new LinkedHashMap<String, AreaMarkerData>();
        var renderedPoints = new LinkedHashMap<String, PointMarkerData>();
        var areaCache = new HashMap<String, AreaRenderCache>();

        for (Area area : areas) {
            var cached = previousLayer == null ? null : previousLayer.byAreaId().get(area.id());
            if (cached == null || !cached.area().equals(area)) {
                cached = buildAreaRender(style, area);
            }
            areaCache.put(area.id(), cached);
            if (cached.areaMarker() != null) {
                renderedAreas.put(area.id(), cached.areaMarker());
            }
            renderedPoints.putAll(cached.points());
        }
        var renderedLayer = new RenderedLayer(descriptor, renderedAreas, renderedPoints);
        return new RenderedLayerCache(List.copyOf(areas), Map.copyOf(areaCache), renderedLayer);
    }

    private AreaRenderCache buildAreaRender(LayerStyle style, Area area) {
        var values = buildValues(area, null);
        String label = templates.expand(style.label(), values, false);
        String detailHtml = templates.expand(style.popup(), values, true);
        String multiLocaleHtml = templates.multiLocaleDetail(
                style.popup(), style.popupTranslations(),
                style.label(), style.labelTranslations(),
                label, values, availableLocales,
                locale -> buildValues(area, locale));
        Integer rgb = resolveRgb(style, area);
        ColorRgba line = new ColorRgba(rgb == null ? style.lineColor().rgb() : rgb, style.lineColor().opacity());
        ColorRgba fill = new ColorRgba(rgb == null ? style.fillColor().rgb() : rgb, style.fillColor().opacity());

        var referencePoints = area.spawns().stream()
                .map(spawn -> new ReferencePoint(spawn.x(), spawn.y(), spawn.z()))
                .toList();
        AreaMarkerData areaMarker = area.footprints().isEmpty() ? null : new AreaMarkerData(
                area.id(),
                label,
                detailHtml,
                multiLocaleHtml,
                area.footprints(),
                line,
                style.lineWidth(),
                fill,
                style.heightMode(),
                style.yLevel(),
                style.heightOffset(),
                style.depthTest(),
                !area.layer().basic(),
                referencePoints
        );

        var points = new LinkedHashMap<String, PointMarkerData>();
        if (area.layer().equals(TownyLayer.TOWNS)) {
            int spawnIndex = 0;
            int outpostIndex = 0;
            for (Spawn spawn : area.spawns()) {
                int pointIndex = spawn.type() == SpawnType.OUTPOST ? ++outpostIndex : 1;
                addSpawnPoint(points, area, spawn, spawnIndex++, pointIndex, values);
            }
        } else if (area.nationSpawn() != null) {
            addSpawnPoint(points, area, area.nationSpawn(), 0, 1, values);
        }
        return new AreaRenderCache(area, areaMarker, Map.copyOf(points));
    }

    private void addSpawnPoint(Map<String, PointMarkerData> points, Area area, Spawn spawn,
                               int index, int pointIndex, Map<String, String> values) {
        ResolvedPoint resolved = resolvePointStyle(area, spawn.type());
        if (resolved == null) {
            return;
        }
        var pointValues = new HashMap<>(values);
        pointValues.put("index", Integer.toString(pointIndex));
        String label = templates.expand(resolved.style().label(), pointValues, false);
        String detailHtml = templates.expand(resolved.style().label(), pointValues, true);
        String multiLocaleHtml = templates.multiLocaleDetail(
                resolved.style().label(), resolved.style().translations(),
                resolved.style().label(), resolved.style().translations(),
                label, pointValues, availableLocales,
                locale -> {
                    var localized = new HashMap<>(buildValues(area, locale));
                    localized.put("index", Integer.toString(pointIndex));
                    return localized;
                });
        String markerId = area.id() + "." + resolved.iconKey() + "." + index;
        var iconSpec = new IconSpec(resolved.iconKey(), resolved.style().icon(),
                resolved.style().anchorX(), resolved.style().anchorY(),
                resolved.style().width(), resolved.style().height());
        points.put(markerId, new PointMarkerData(markerId, spawn.x(), spawn.y(), spawn.z(),
                iconSpec, label, detailHtml, multiLocaleHtml));
    }

    /**
     * Resolves spawn point icon and style with priority:
     * {@code ruined-spawn -> war-spawn -> capital-spawn -> town-levels (Towny town size/type) -> town-spawn}.
     */
    @Nullable ResolvedPoint resolvePointStyle(Area area, SpawnType type) {
        if (type != SpawnType.TOWN) {
            PointStyle style = settings.spawnPoints().get(type);
            return style == null ? null : new ResolvedPoint(type.key(), style);
        }
        if (area.ruined()) {
            PointStyle ruined = settings.spawnPoints().get(SpawnType.RUINED);
            if (ruined != null) {
                return new ResolvedPoint(SpawnType.RUINED.key(), ruined);
            }
        }
        if (!area.warStatus().isEmpty() || !area.enemies().isEmpty()) {
            PointStyle war = settings.spawnPoints().get(SpawnType.WAR);
            if (war != null) {
                return new ResolvedPoint(SpawnType.WAR.key(), war);
            }
        }
        if (area.details().capital()) {
            PointStyle capital = settings.spawnPoints().get(SpawnType.CAPITAL);
            if (capital != null) {
                return new ResolvedPoint(SpawnType.CAPITAL.key(), capital);
            }
        }
        var levelMatch = TownLevelMatcher.findMatch(area.townLevel(), area.townType(), settings.townLevelPoints());
        if (levelMatch != null) {
            return new ResolvedPoint("town-level-" + levelMatch.key(), levelMatch.value());
        }
        PointStyle fallback = settings.spawnPoints().get(SpawnType.TOWN);
        return fallback == null ? null : new ResolvedPoint(SpawnType.TOWN.key(), fallback);
    }

    private static Set<String> computeAvailableLocales(TownySettings settings) {
        var locales = new TreeSet<String>();
        locales.addAll(settings.plotTypeTranslations().keySet());
        locales.addAll(settings.townTypeTranslations().keySet());
        locales.addAll(settings.warStatusTranslations().keySet());
        locales.addAll(settings.booleanTranslations().keySet());
        return Set.copyOf(locales);
    }

    private Map<String, String> buildValues(Area area, @Nullable String locale) {
        List<String> residents = area.residents();
        int visible = Math.min(residents.size(), settings.residentListLimit());
        String residentList = String.join(", ", residents.subList(0, visible));
        if (visible > 0 && residents.size() > visible) {
            residentList += " (+" + (residents.size() - visible) + ")";
        }
        Map<String, String> plotTypes = locale == null
                ? settings.plotTypeLabels()
                : settings.plotTypeTranslations().getOrDefault(locale, settings.plotTypeLabels());
        Map<String, String> townTypes = locale == null
                ? settings.townTypeLabels()
                : settings.townTypeTranslations().getOrDefault(locale, settings.townTypeLabels());
        Map<String, String> warStatuses = locale == null
                ? settings.warStatusLabels()
                : settings.warStatusTranslations().getOrDefault(locale, settings.warStatusLabels());
        Map<String, String> booleans = locale == null
                ? settings.booleanLabels()
                : settings.booleanTranslations().getOrDefault(locale, settings.booleanLabels());

        String rawType = area.type();
        String displayType = translateKey(rawType, plotTypes);
        String displayTownType = translateKey(area.townType(), townTypes);
        String displayWarStatus = translateWarStatus(area.warStatus(), warStatuses);
        var details = area.details();
        return Map.ofEntries(
                Map.entry("town", settings.formatTownName(area.town())),
                Map.entry("nation", settings.formatNationName(area.nation())),
                Map.entry("mayor", area.mayor()),
                Map.entry("king", area.king()),
                Map.entry("owner", area.owner()),
                Map.entry("type", displayType),
                Map.entry("town-type", displayTownType),
                Map.entry("town-level", area.townLevel() > 0 ? Integer.toString(area.townLevel()) : ""),
                Map.entry("price", PopupTemplateRenderer.formatPrice(area.price())),
                Map.entry("enemies", String.join(", ", area.enemies().stream().map(settings::formatNationName).toList())),
                Map.entry("enemy-count", Integer.toString(area.enemies().size())),
                Map.entry("war-status", displayWarStatus),
                Map.entry("neutral", formatBool(area.neutral(), booleans)),
                Map.entry("ruined", formatBool(area.ruined(), booleans)),
                Map.entry("plot-count", Integer.toString(area.plotCount())),
                Map.entry("resident-count", Integer.toString(area.residentCount())),
                Map.entry("residents", residentList),
                Map.entry("bank", details.bank()),
                Map.entry("tax", details.tax()),
                Map.entry("founded", details.founded()),
                Map.entry("board", details.board()),
                Map.entry("assistants", String.join(", ", details.assistants())),
                Map.entry("trusted", String.join(", ", details.trusted())),
                Map.entry("capital", formatBool(details.capital(), booleans)),
                Map.entry("pvp", formatBool(details.pvp(), booleans)),
                Map.entry("mobs", formatBool(details.mobs(), booleans)),
                Map.entry("explosion", formatBool(details.explosion(), booleans)),
                Map.entry("fire", formatBool(details.fire(), booleans)),
                Map.entry("public", formatBool(details.isPublic(), booleans)),
                Map.entry("upkeep", formatBool(details.upkeep(), booleans))
        );
    }

    private static String translateKey(String raw, Map<String, String> labels) {
        if (raw.isEmpty() || labels.isEmpty()) {
            return raw;
        }
        String direct = labels.get(raw);
        if (direct != null) {
            return direct;
        }
        String normalized = raw.strip().toLowerCase(Locale.ROOT);
        String lower = labels.get(normalized);
        if (lower != null) {
            return lower;
        }
        String slug = TownLevelMatcher.normalizeKey(raw);
        return labels.getOrDefault(slug, raw);
    }

    private static String translateWarStatus(String raw, Map<String, String> labels) {
        if (raw.isEmpty() || labels.isEmpty()) {
            return raw;
        }
        String direct = labels.get(raw.toLowerCase(Locale.ROOT));
        if (direct != null) {
            return direct;
        }
        if (raw.startsWith("Siege: ")) {
            String prefix = labels.get("siege");
            if (prefix != null) {
                return prefix + ": " + raw.substring("Siege: ".length());
            }
        } else if (raw.startsWith("FlagWar ")) {
            String prefix = labels.get("flagwar");
            if (prefix != null) {
                return prefix + " " + raw.substring("FlagWar ".length());
            }
        }
        return raw;
    }

    private static String formatBool(boolean value, Map<String, String> labels) {
        String key = Boolean.toString(value);
        return labels.getOrDefault(key, key);
    }

    private static @Nullable Integer resolveRgb(LayerStyle style, Area area) {
        return switch (style.colorSource()) {
            case FIXED -> null;
            case TOWN -> area.townColor();
            case NATION -> area.nationColor();
            case OWNER -> ColorUtil.ownerColor(area.owner());
        };
    }

    private static Map<String, IconSpec> collectDeclaredIcons(TownySettings settings) {
        var icons = new LinkedHashMap<String, IconSpec>();
        settings.spawnPoints().forEach((type, style) -> icons.put(type.key(),
                new IconSpec(type.key(), style.icon(), style.anchorX(), style.anchorY(), style.width(), style.height())));
        settings.townLevelPoints().forEach((rawKey, style) -> {
            String key = "town-level-" + TownLevelMatcher.normalizeKey(rawKey);
            icons.putIfAbsent(key, new IconSpec(key, style.icon(), style.anchorX(), style.anchorY(),
                    style.width(), style.height()));
        });
        return Map.copyOf(icons);
    }

    record ResolvedPoint(String iconKey, PointStyle style) {}

    private record AreaRenderCache(Area area, @Nullable AreaMarkerData areaMarker, Map<String, PointMarkerData> points) {}

    private record RenderedLayerCache(List<Area> areas, Map<String, AreaRenderCache> byAreaId,
                                      RenderedLayer renderedLayer) {}

    private record RenderedWorldCache(List<Area> areas, Map<TownyLayer, RenderedLayerCache> layers,
                                      Map<String, RenderedLayer> layersById) {}
}
