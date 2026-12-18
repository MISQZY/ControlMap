package org.misqzy.controlmap.map.bluemap;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.flowpowered.math.vector.Vector2d;
import de.bluecolored.bluemap.api.markers.ExtrudeMarker;
import de.bluecolored.bluemap.api.markers.Marker;
import de.bluecolored.bluemap.api.markers.MarkerSet;
import de.bluecolored.bluemap.api.markers.POIMarker;
import de.bluecolored.bluemap.api.markers.ShapeMarker;
import de.bluecolored.bluemap.api.math.Color;
import de.bluecolored.bluemap.api.math.Shape;
import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.geometry.Footprint;
import org.misqzy.controlmap.core.geometry.Footprint.Point;
import org.misqzy.controlmap.core.model.AreaMarkerData;
import org.misqzy.controlmap.core.model.FrameMetadata;
import org.misqzy.controlmap.core.model.HeightMode;
import org.misqzy.controlmap.core.model.LayerDescriptor;
import org.misqzy.controlmap.core.model.PointMarkerData;
import org.misqzy.controlmap.core.model.RenderFrame;
import org.misqzy.controlmap.core.model.RenderedLayer;
import org.misqzy.controlmap.core.model.WorldRef;

/**
 * Converts map-agnostic {@link RenderFrame}s into BlueMap {@link MarkerSet}s with incremental caching.
 */
public final class BlueMapFrameAdapter {
    private Map<WorldRef, Map<String, RenderedLayer>> previousWorlds = Map.of();
    private Map<UUID, CachedWorld> cachedWorlds = Map.of();
    private Map<UUID, Map<String, MarkerSet>> previousFrame = Map.of();

    public synchronized Map<UUID, Map<String, MarkerSet>> adapt(RenderFrame frame) {
        if (frame.worlds() == previousWorlds) {
            return previousFrame;
        }
        Map<UUID, CachedWorld> nextWorlds = new HashMap<>();
        Map<UUID, Map<String, MarkerSet>> result = new HashMap<>();
        frame.worlds().forEach((world, layers) -> {
            CachedWorld cached = cachedWorlds.get(world.id());
            if (cached == null || !cached.source().equals(layers)) {
                cached = adaptWorld(layers, cached);
            }
            nextWorlds.put(world.id(), cached);
            result.put(world.id(), cached.sets());
        });
        cachedWorlds = Map.copyOf(nextWorlds);
        previousWorlds = frame.worlds();
        previousFrame = Map.copyOf(result);
        return previousFrame;
    }

    public Map<String, MarkerSet> emptyLayerSets(FrameMetadata metadata) {
        Map<String, MarkerSet> sets = new HashMap<>();
        for (LayerDescriptor descriptor : metadata.layers()) {
            sets.put(descriptor.id(), createMarkerSet(descriptor));
        }
        return Map.copyOf(sets);
    }

    private CachedWorld adaptWorld(Map<String, RenderedLayer> layers, @Nullable CachedWorld previousWorld) {
        var cachedLayers = new HashMap<String, CachedLayer>();
        var sets = new HashMap<String, MarkerSet>();
        layers.forEach((layerId, layer) -> {
            CachedLayer previousLayer = previousWorld == null ? null : previousWorld.layers().get(layerId);
            CachedLayer adapted = previousLayer != null && previousLayer.source().equals(layer)
                    ? previousLayer
                    : adaptLayer(layer, previousLayer);
            cachedLayers.put(layerId, adapted);
            sets.put(layerId, adapted.set());
        });
        return new CachedWorld(layers, Map.copyOf(cachedLayers), Map.copyOf(sets));
    }

    private CachedLayer adaptLayer(RenderedLayer layer, @Nullable CachedLayer previousLayer) {
        MarkerSet set = previousLayer != null && previousLayer.source().descriptor().equals(layer.descriptor())
                ? previousLayer.set()
                : createMarkerSet(layer.descriptor());
        Map<String, Marker> setMarkers = set.getMarkers();
        boolean reusedSet = previousLayer != null && previousLayer.set() == set;

        var areaCache = new HashMap<String, CachedArea>();
        layer.areas().forEach((areaId, areaData) -> {
            CachedArea prev = reusedSet ? previousLayer.areas().get(areaId) : null;
            if (prev == null || !prev.source().equals(areaData)) {
                Map<String, Marker> created = buildAreaMarkers(areaData);
                setMarkers.putAll(created);
                if (prev != null) {
                    for (String oldKey : prev.markers().keySet()) {
                        if (!created.containsKey(oldKey)) {
                            setMarkers.remove(oldKey);
                        }
                    }
                }
                prev = new CachedArea(areaData, created);
            }
            areaCache.put(areaId, prev);
        });
        if (reusedSet) {
            previousLayer.areas().forEach((areaId, prev) -> {
                if (!areaCache.containsKey(areaId)) {
                    prev.markers().keySet().forEach(setMarkers::remove);
                }
            });
        }

        var pointCache = new HashMap<String, CachedPoint>();
        layer.points().forEach((pointId, pointData) -> {
            CachedPoint prev = reusedSet ? previousLayer.points().get(pointId) : null;
            if (prev == null || !prev.source().equals(pointData)) {
                POIMarker marker = buildPointMarker(pointData);
                setMarkers.put(pointId, marker);
                prev = new CachedPoint(pointData, marker);
            }
            pointCache.put(pointId, prev);
        });
        if (reusedSet) {
            previousLayer.points().forEach((pointId, prev) -> {
                if (!pointCache.containsKey(pointId)) {
                    setMarkers.remove(pointId);
                }
            });
        }
        return new CachedLayer(layer, set, Map.copyOf(areaCache), Map.copyOf(pointCache));
    }

    private static MarkerSet createMarkerSet(LayerDescriptor descriptor) {
        return MarkerSet.builder()
                .label(descriptor.name())
                .defaultHidden(descriptor.hiddenByDefault())
                .sorting(descriptor.sorting())
                .build();
    }

    private static Map<String, Marker> buildAreaMarkers(AreaMarkerData area) {
        var markers = new HashMap<String, Marker>();
        Color line = new Color(area.lineColor().rgb(), area.lineColor().opacity());
        Color fill = new Color(area.fillColor().rgb(), area.fillColor().opacity());
        int index = 0;
        for (Footprint footprint : area.footprints()) {
            if (footprint.outline().size() < 3) {
                continue;
            }
            markers.put(area.id() + "." + index++, buildFootprintMarker(area, footprint, line, fill));
        }
        return Map.copyOf(markers);
    }

    private static Marker buildFootprintMarker(AreaMarkerData area, Footprint footprint, Color line, Color fill) {
        Shape outline = shape(footprint.outline());
        Shape[] holes = footprint.holes().stream()
                .filter(ring -> ring.size() >= 3)
                .map(BlueMapFrameAdapter::shape)
                .toArray(Shape[]::new);
        if (area.heightMode() == HeightMode.EXTRUDE) {
            float minY = Math.min(area.yLevel(), area.yLevel() + area.heightOffset());
            float maxY = Math.max(area.yLevel(), area.yLevel() + area.heightOffset());
            return ExtrudeMarker.builder()
                    .shape(outline, minY, maxY)
                    .holes(holes)
                    .centerPosition()
                    .label(area.label())
                    .detail(area.multiLocaleHtml())
                    .listed(area.listed())
                    .lineColor(line)
                    .lineWidth(area.lineWidth())
                    .fillColor(fill)
                    .depthTestEnabled(area.depthTest())
                    .build();
        }
        return ShapeMarker.builder()
                .shape(outline, resolveHeight(area, outline))
                .holes(holes)
                .centerPosition()
                .label(area.label())
                .detail(area.multiLocaleHtml())
                .listed(area.listed())
                .lineColor(line)
                .lineWidth(area.lineWidth())
                .fillColor(fill)
                .depthTestEnabled(area.depthTest())
                .build();
    }

    private static POIMarker buildPointMarker(PointMarkerData point) {
        var builder = POIMarker.builder()
                .position(point.x(), point.y(), point.z())
                .icon(point.icon().path(), point.icon().anchorX(), point.icon().anchorY())
                .label(point.label())
                .detail(point.multiLocaleHtml())
                .listed(point.listed());
        if (point.minDistance() > 0) {
            builder.minDistance(point.minDistance());
        }
        if (point.maxDistance() > 0) {
            builder.maxDistance(point.maxDistance());
        }
        return builder.build();
    }

    private static float resolveHeight(AreaMarkerData area, Shape outline) {
        if (area.heightMode() == HeightMode.FIXED || area.referencePoints().isEmpty()) {
            return area.yLevel();
        }
        Vector2d center = outline.getMin().add(outline.getMax()).div(2);
        return area.referencePoints().stream()
                .min(Comparator.comparingDouble(ref -> ref.distanceSquared(center.getX(), center.getY())))
                .map(ref -> (float) (ref.y() + area.heightOffset()))
                .orElse(area.yLevel());
    }

    private static Shape shape(List<Point> ring) {
        return new Shape(ring.stream().map(point -> new Vector2d(point.x(), point.z())).toList());
    }

    private record CachedArea(AreaMarkerData source, Map<String, Marker> markers) {}

    private record CachedPoint(PointMarkerData source, POIMarker marker) {}

    private record CachedLayer(RenderedLayer source, MarkerSet set,
                               Map<String, CachedArea> areas, Map<String, CachedPoint> points) {}

    private record CachedWorld(Map<String, RenderedLayer> source,
                               Map<String, CachedLayer> layers, Map<String, MarkerSet> sets) {}
}
