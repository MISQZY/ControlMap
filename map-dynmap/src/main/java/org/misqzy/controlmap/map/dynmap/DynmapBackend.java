package org.misqzy.controlmap.map.dynmap;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;

import org.dynmap.DynmapCommonAPI;
import org.dynmap.DynmapCommonAPIListener;
import org.dynmap.markers.AreaMarker;
import org.dynmap.markers.Marker;
import org.dynmap.markers.MarkerAPI;
import org.dynmap.markers.MarkerIcon;
import org.dynmap.markers.MarkerSet;
import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.geometry.Footprint;
import org.misqzy.controlmap.core.geometry.PlotGeometry;
import org.misqzy.controlmap.core.model.AreaMarkerData;
import org.misqzy.controlmap.core.model.FrameMetadata;
import org.misqzy.controlmap.core.model.HeightMode;
import org.misqzy.controlmap.core.model.IconSpec;
import org.misqzy.controlmap.core.model.LayerDescriptor;
import org.misqzy.controlmap.core.model.PointMarkerData;
import org.misqzy.controlmap.core.model.RenderFrame;
import org.misqzy.controlmap.core.model.RenderedLayer;
import org.misqzy.controlmap.core.model.WorldRef;
import org.misqzy.controlmap.core.module.MapPlatformContext;

final class DynmapBackend {
    private final Object stateLock = new Object();
    private final AtomicLong generation = new AtomicLong();
    private final Set<String> managedSets = new HashSet<>();
    private final Set<String> createdIcons = new HashSet<>();
    private final Map<String, LayerDescriptor> lastDescriptors = new HashMap<>();
    private final Map<String, Map<WorldRef, RenderedLayer>> lastLayerStates = new HashMap<>();
    private final Map<String, PreparedLayer> preparedLayerCache = new ConcurrentHashMap<>();
    private final Map<String, String> loadedIconPaths = new ConcurrentHashMap<>();
    private final Set<String> warnedIcons = ConcurrentHashMap.newKeySet();
    private volatile @Nullable DynmapCommonAPI dynmapApi;
    private @Nullable DynmapCommonAPIListener listener;
    private volatile @Nullable MapPlatformContext context;
    private volatile boolean closed;

    void enable(MapPlatformContext context, FrameMetadata metadata) {
        this.context = context;
        synchronized (stateLock) {
            this.closed = false;
            warnedIcons.clear();
            loadedIconPaths.clear();
            preparedLayerCache.clear();
            lastDescriptors.clear();
            lastLayerStates.clear();
        }
        if (listener == null) {
            listener = new DynmapCommonAPIListener() {
                @Override
                public void apiEnabled(DynmapCommonAPI api) {
                    dynmapApi = api;
                    synchronized (stateLock) {
                        loadedIconPaths.clear();
                        preparedLayerCache.clear();
                        lastDescriptors.clear();
                        lastLayerStates.clear();
                    }
                    generation.incrementAndGet();
                    context.requestRepublish().run();
                }

                @Override
                public void apiDisabled(DynmapCommonAPI api) {
                    if (dynmapApi == api) {
                        dynmapApi = null;
                    }
                }
            };
            DynmapCommonAPIListener.register(listener);
        }
    }

    void updateMetadata(FrameMetadata metadata) {
        synchronized (stateLock) {
            warnedIcons.clear();
            loadedIconPaths.clear();
            preparedLayerCache.clear();
            lastDescriptors.clear();
        }
    }

    boolean isReady() {
        DynmapCommonAPI api = dynmapApi;
        return api != null && api.markerAPIInitialized() && api.getMarkerAPI() != null;
    }

    long readinessGeneration() {
        return generation.get();
    }

    void publish(RenderFrame frame) {
        if (closed) {
            return;
        }
        // Heavy geometry splitting (PlotGeometry.splitHoles) and icon disk I/O run here on the async thread.
        PreparedFrame prepared = prepareAsync(frame);
        MapPlatformContext currentContext = context;
        if (currentContext != null) {
            currentContext.environment().runGlobal(() -> {
                try {
                    publishPreparedOnMain(prepared);
                } catch (RuntimeException | LinkageError exception) {
                    currentContext.environment().logger().log(Level.WARNING, "Could not publish markers to Dynmap", exception);
                }
            });
        } else {
            publishPreparedOnMain(prepared);
        }
    }

    void publishPreparedOnMain(PreparedFrame prepared) {
        if (closed) {
            return;
        }
        DynmapCommonAPI api = dynmapApi;
        if (api == null || !api.markerAPIInitialized()) {
            return;
        }
        MarkerAPI markerApi = api.getMarkerAPI();
        if (markerApi == null) {
            return;
        }
        publishPreparedWithApi(markerApi, prepared);
    }

    void publishWithApi(MarkerAPI markerApi, RenderFrame frame) {
        publishPreparedWithApi(markerApi, prepareAsync(frame));
    }

    PreparedFrame prepareAsync(RenderFrame frame) {
        Map<String, IconSpec> iconsToPreload = new HashMap<>(frame.metadata().icons());
        Map<String, Map<WorldRef, RenderedLayer>> byLayer = new HashMap<>();
        frame.worlds().forEach((world, layers) -> layers.forEach((layerId, rendered) -> {
            byLayer.computeIfAbsent(layerId, ignored -> new HashMap<>()).put(world, rendered);
            rendered.points().values().forEach(point -> iconsToPreload.putIfAbsent(point.icon().key(), point.icon()));
        }));
        Map<String, byte[]> preloadedIcons = preloadIconsAsync(iconsToPreload);

        Map<String, PreparedLayer> preparedLayers = new HashMap<>();
        for (LayerDescriptor descriptor : frame.metadata().layers()) {
            Map<WorldRef, RenderedLayer> currentWorldLayers = Map.copyOf(byLayer.getOrDefault(descriptor.id(), Map.of()));
            PreparedLayer cached = preparedLayerCache.get(descriptor.id());
            if (cached != null && Objects.equals(cached.rawWorlds(), currentWorldLayers)) {
                preparedLayers.put(descriptor.id(), cached);
                continue;
            }
            List<PreparedArea> areas = new ArrayList<>();
            List<PreparedPoint> points = new ArrayList<>();
            currentWorldLayers.forEach((world, layer) -> {
                String worldName = world.name();
                if (worldName.isEmpty()) {
                    return;
                }
                layer.areas().forEach((areaId, area) -> prepareArea(worldName, area, areas));
                layer.points().forEach((pointId, point) -> points.add(new PreparedPoint(
                        worldName + "." + point.id(), worldName, point)));
            });
            PreparedLayer built = new PreparedLayer(currentWorldLayers, List.copyOf(areas), List.copyOf(points));
            preparedLayerCache.put(descriptor.id(), built);
            preparedLayers.put(descriptor.id(), built);
        }
        preparedLayerCache.keySet().retainAll(preparedLayers.keySet());
        return new PreparedFrame(frame.metadata(), Map.copyOf(preparedLayers), Map.copyOf(preloadedIcons));
    }

    private Map<String, byte[]> preloadIconsAsync(Map<String, IconSpec> icons) {
        MapPlatformContext currentContext = context;
        if (currentContext == null || icons.isEmpty()) {
            return Map.of();
        }
        Map<String, byte[]> loaded = new HashMap<>();
        for (IconSpec spec : icons.values()) {
            String iconId = DynmapPlatformModule.iconId(spec.key());
            String existingPath = loadedIconPaths.get(iconId);
            if (existingPath != null && existingPath.equals(spec.path())) {
                continue;
            }
            var bytesOpt = currentContext.environment().loadIconBytes(spec.path());
            if (bytesOpt.isPresent()) {
                loaded.put(spec.path(), bytesOpt.get());
            } else if (warnedIcons.add(spec.path())) {
                currentContext.environment().logger().warning("dynmap: icon image not found for path '" + spec.path() + "'");
            }
        }
        return loaded;
    }

    private static void prepareArea(String worldName, AreaMarkerData area, List<PreparedArea> out) {
        int index = 0;
        for (Footprint footprint : area.footprints()) {
            for (List<Footprint.Point> ring : PlotGeometry.splitHoles(footprint)) {
                if (ring.size() < 3) {
                    continue;
                }
                double[] xs = new double[ring.size()];
                double[] zs = new double[ring.size()];
                double sumX = 0.0;
                double sumZ = 0.0;
                for (int i = 0; i < ring.size(); i++) {
                    xs[i] = ring.get(i).x();
                    zs[i] = ring.get(i).z();
                    sumX += xs[i];
                    sumZ += zs[i];
                }
                double minY;
                double maxY;
                if (area.heightMode() == HeightMode.EXTRUDE) {
                    minY = Math.min(area.yLevel(), area.yLevel() + area.heightOffset());
                    maxY = Math.max(area.yLevel(), area.yLevel() + area.heightOffset());
                } else {
                    double y = resolveFlatY(area, sumX / ring.size(), sumZ / ring.size());
                    minY = y;
                    maxY = y;
                }
                String markerId = worldName + "." + area.id() + "." + index++;
                out.add(new PreparedArea(
                        markerId, worldName, area.label(), area.detailHtml(),
                        xs, zs, minY, maxY,
                        area.lineWidth(), area.lineColor().opacity(), area.lineColor().rgb(),
                        area.fillColor().opacity(), area.fillColor().rgb()
                ));
            }
        }
    }

    void publishPreparedWithApi(MarkerAPI markerApi, PreparedFrame prepared) {
        synchronized (stateLock) {
            if (closed) {
                return;
            }
            registerIcons(markerApi, prepared.metadata(), prepared.preloadedIcons());

            Set<String> activeSetIds = new HashSet<>();
            for (LayerDescriptor descriptor : prepared.metadata().layers()) {
                activeSetIds.add(DynmapPlatformModule.setId(descriptor.id()));
            }

            var setIterator = managedSets.iterator();
            while (setIterator.hasNext()) {
                String existingId = setIterator.next();
                if (!activeSetIds.contains(existingId)) {
                    MarkerSet stale = markerApi.getMarkerSet(existingId);
                    if (stale != null) {
                        stale.deleteMarkerSet();
                    }
                    setIterator.remove();
                    lastDescriptors.remove(existingId);
                    lastLayerStates.remove(existingId);
                }
            }

            for (LayerDescriptor descriptor : prepared.metadata().layers()) {
                String id = DynmapPlatformModule.setId(descriptor.id());
                MarkerSet set = markerApi.getMarkerSet(id);
                boolean recreated = false;
                if (set == null) {
                    set = markerApi.createMarkerSet(id, descriptor.name(), null, false);
                    recreated = true;
                }
                if (set == null) {
                    continue;
                }
                managedSets.add(id);
                if (recreated || !descriptor.equals(lastDescriptors.get(id))) {
                    set.setMarkerSetLabel(descriptor.name());
                    set.setHideByDefault(descriptor.hiddenByDefault());
                    set.setLayerPriority(descriptor.sorting());
                    lastDescriptors.put(id, descriptor);
                }
                PreparedLayer preparedLayer = prepared.layers().get(descriptor.id());
                Map<WorldRef, RenderedLayer> currentWorldLayers = preparedLayer == null
                        ? Map.of() : preparedLayer.rawWorlds();
                if (recreated || !Objects.equals(lastLayerStates.get(id), currentWorldLayers)) {
                    syncMarkerSet(markerApi, set, preparedLayer, prepared.preloadedIcons());
                    lastLayerStates.put(id, currentWorldLayers);
                }
            }
        }
    }

    void disable() {
        closed = true;
        synchronized (stateLock) {
            DynmapCommonAPI api = dynmapApi;
            if (api != null && api.markerAPIInitialized() && api.getMarkerAPI() != null) {
                MarkerAPI markerApi = api.getMarkerAPI();
                cleanupWithApi(markerApi);
            }
            managedSets.clear();
            createdIcons.clear();
            loadedIconPaths.clear();
            preparedLayerCache.clear();
            lastDescriptors.clear();
            lastLayerStates.clear();
        }
        if (listener != null) {
            DynmapCommonAPIListener.unregister(listener);
            listener = null;
        }
        dynmapApi = null;
    }

    void cleanupWithApi(MarkerAPI markerApi) {
        for (String id : managedSets) {
            MarkerSet set = markerApi.getMarkerSet(id);
            if (set != null) {
                set.deleteMarkerSet();
            }
        }
        for (String iconId : createdIcons) {
            MarkerIcon icon = markerApi.getMarkerIcon(iconId);
            if (icon != null) {
                icon.deleteIcon();
            }
        }
    }

    private void syncMarkerSet(MarkerAPI markerApi, MarkerSet set, @Nullable PreparedLayer preparedLayer,
                               Map<String, byte[]> preloadedIcons) {
        Set<String> keepAreas = new HashSet<>();
        Set<String> keepPoints = new HashSet<>();

        if (preparedLayer != null) {
            for (PreparedArea area : preparedLayer.areas()) {
                keepAreas.add(area.markerId());
                AreaMarker marker = set.findAreaMarker(area.markerId());
                if (marker == null) {
                    marker = set.createAreaMarker(area.markerId(), area.label(), false,
                            area.worldName(), area.xs(), area.zs(), false);
                } else {
                    marker.setCornerLocations(area.xs(), area.zs());
                    marker.setLabel(area.label(), false);
                }
                if (marker != null) {
                    marker.setDescription(area.detailHtml());
                    marker.setLineStyle(area.lineWidth(), area.lineOpacity(), area.lineRgb());
                    marker.setFillStyle(area.fillOpacity(), area.fillRgb());
                    marker.setRangeY(area.maxY(), area.minY());
                }
            }
            for (PreparedPoint item : preparedLayer.points()) {
                syncPoint(markerApi, set, item, preloadedIcons, keepPoints);
            }
        }

        for (AreaMarker existing : List.copyOf(set.getAreaMarkers())) {
            if (!keepAreas.contains(existing.getMarkerID())) {
                existing.deleteMarker();
            }
        }
        for (Marker existing : List.copyOf(set.getMarkers())) {
            if (!keepPoints.contains(existing.getMarkerID())) {
                existing.deleteMarker();
            }
        }
    }

    private static double resolveFlatY(AreaMarkerData area, double centerX, double centerZ) {
        if (area.heightMode() == HeightMode.FIXED || area.referencePoints().isEmpty()) {
            return area.yLevel();
        }
        return area.referencePoints().stream()
                .min(Comparator.comparingDouble(ref -> ref.distanceSquared(centerX, centerZ)))
                .map(ref -> ref.y() + area.heightOffset())
                .orElse((double) area.yLevel());
    }

    private void syncPoint(MarkerAPI markerApi, MarkerSet set, PreparedPoint item,
                           Map<String, byte[]> preloadedIcons, Set<String> keepIds) {
        PointMarkerData point = item.point();
        MarkerIcon icon = resolveIcon(markerApi, point.icon(), preloadedIcons);
        if (icon == null) {
            return;
        }
        keepIds.add(item.markerId());
        Marker marker = set.findMarker(item.markerId());
        if (marker == null) {
            marker = set.createMarker(item.markerId(), point.label(), false, item.worldName(),
                    point.x(), point.y(), point.z(), icon, false);
        } else {
            marker.setLocation(item.worldName(), point.x(), point.y(), point.z());
            marker.setLabel(point.label(), false);
            marker.setMarkerIcon(icon);
        }
        if (marker != null) {
            marker.setDescription(point.detailHtml());
        }
    }

    private void registerIcons(MarkerAPI markerApi, FrameMetadata metadata, Map<String, byte[]> preloadedIcons) {
        for (IconSpec spec : metadata.icons().values()) {
            resolveIcon(markerApi, spec, preloadedIcons);
        }
    }

    private @Nullable MarkerIcon resolveIcon(MarkerAPI markerApi, IconSpec spec, Map<String, byte[]> preloadedIcons) {
        String iconId = DynmapPlatformModule.iconId(spec.key());
        String loadedPath = loadedIconPaths.get(iconId);
        if (loadedPath != null && loadedPath.equals(spec.path())) {
            MarkerIcon existing = markerApi.getMarkerIcon(iconId);
            if (existing != null) {
                return existing;
            }
            // Icon was externally removed (e.g. /dynmap reload); invalidate and schedule async preload.
            loadedIconPaths.remove(iconId);
            MapPlatformContext currentContext = context;
            if (currentContext != null && !preloadedIcons.containsKey(spec.path())) {
                currentContext.requestRepublish().run();
            }
        }
        byte[] bytes = preloadedIcons.get(spec.path());
        if (bytes == null) {
            return markerApi.getMarkerIcon("default");
        }
        MarkerIcon icon = markerApi.getMarkerIcon(iconId);
        if (icon != null) {
            icon.setMarkerIconImage(new ByteArrayInputStream(bytes));
        } else {
            icon = markerApi.createMarkerIcon(iconId, spec.key(), new ByteArrayInputStream(bytes));
            if (icon != null) {
                createdIcons.add(iconId);
            }
        }
        if (icon != null) {
            loadedIconPaths.put(iconId, spec.path());
            return icon;
        }
        MapPlatformContext currentContext = context;
        if (currentContext != null && warnedIcons.add(iconId)) {
            currentContext.environment().logger().warning("dynmap: failed to create marker icon '" + iconId + "'");
        }
        return markerApi.getMarkerIcon("default");
    }

    record PreparedArea(String markerId, String worldName, String label, String detailHtml,
                        double[] xs, double[] zs, double minY, double maxY,
                        int lineWidth, float lineOpacity, int lineRgb,
                        float fillOpacity, int fillRgb) {}

    record PreparedPoint(String markerId, String worldName, PointMarkerData point) {}

    record PreparedLayer(Map<WorldRef, RenderedLayer> rawWorlds,
                         List<PreparedArea> areas, List<PreparedPoint> points) {}

    record PreparedFrame(FrameMetadata metadata, Map<String, PreparedLayer> layers,
                         Map<String, byte[]> preloadedIcons) {}
}
