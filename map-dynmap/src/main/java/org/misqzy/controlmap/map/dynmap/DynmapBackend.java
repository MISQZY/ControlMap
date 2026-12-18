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
import java.util.concurrent.atomic.AtomicReference;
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
    private final AtomicLong cacheEpoch = new AtomicLong();
    private final AtomicReference<@Nullable PreparedFrame> pendingMainPublish = new AtomicReference<>();
    private final Set<String> managedSets = new HashSet<>();
    private final Set<String> createdIcons = new HashSet<>();
    private final Map<String, LayerDescriptor> lastDescriptors = new HashMap<>();
    private final Map<String, Map<WorldRef, RenderedLayer>> lastLayerStates = new HashMap<>();
    private final Map<String, PreparedLayer> preparedLayerCache = new ConcurrentHashMap<>();
    private final Map<String, String> loadedIconPaths = new ConcurrentHashMap<>();
    private final Set<String> failedIcons = ConcurrentHashMap.newKeySet();
    private final Set<String> warnedIcons = ConcurrentHashMap.newKeySet();
    private volatile @Nullable DynmapCommonAPI dynmapApi;
    private @Nullable DynmapCommonAPIListener listener;
    private volatile @Nullable MapPlatformContext context;
    private volatile boolean closed;

    void enable(MapPlatformContext context, FrameMetadata metadata) {
        this.context = context;
        DynmapCommonAPIListener toRegister = null;
        synchronized (stateLock) {
            this.closed = false;
            pendingMainPublish.set(null);
            warnedIcons.clear();
            failedIcons.clear();
            loadedIconPaths.clear();
            cacheEpoch.incrementAndGet();
            preparedLayerCache.clear();
            lastDescriptors.clear();
            lastLayerStates.clear();
            if (listener == null) {
                toRegister = new DynmapCommonAPIListener() {
                    @Override
                    public void apiEnabled(DynmapCommonAPI api) {
                        dynmapApi = api;
                        synchronized (stateLock) {
                            managedSets.clear();
                            createdIcons.clear();
                            failedIcons.clear();
                            loadedIconPaths.clear();
                            cacheEpoch.incrementAndGet();
                            preparedLayerCache.clear();
                            lastDescriptors.clear();
                            lastLayerStates.clear();
                        }
                        generation.incrementAndGet();
                        MapPlatformContext current = DynmapBackend.this.context;
                        if (current != null && !closed) {
                            current.requestRepublish().run();
                        }
                    }

                    @Override
                    public void apiDisabled(DynmapCommonAPI api) {
                        if (dynmapApi == api) {
                            dynmapApi = null;
                        }
                    }
                };
                listener = toRegister;
            }
        }
        if (toRegister != null) {
            DynmapCommonAPIListener.register(toRegister);
        }
    }

    void updateMetadata(FrameMetadata metadata) {
        synchronized (stateLock) {
            warnedIcons.clear();
            failedIcons.clear();
            loadedIconPaths.clear();
            cacheEpoch.incrementAndGet();
            preparedLayerCache.clear();
            lastDescriptors.clear();
            lastLayerStates.clear();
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
            boolean shouldSchedule = pendingMainPublish.getAndSet(prepared) == null;
            if (shouldSchedule) {
                currentContext.environment().runGlobal(() -> {
                    PreparedFrame latest = pendingMainPublish.getAndSet(null);
                    if (latest == null) {
                        return;
                    }
                    try {
                        publishPreparedOnMain(latest);
                    } catch (RuntimeException | LinkageError exception) {
                        currentContext.environment().logger().log(Level.WARNING, "Could not publish markers to Dynmap", exception);
                    }
                });
            }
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
        long epoch = cacheEpoch.get();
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
            if (cacheEpoch.get() == epoch) {
                preparedLayerCache.put(descriptor.id(), built);
            }
            preparedLayers.put(descriptor.id(), built);
        }
        if (cacheEpoch.get() == epoch) {
            preparedLayerCache.keySet().retainAll(preparedLayers.keySet());
        }
        return new PreparedFrame(frame.metadata(), Map.copyOf(preparedLayers), Map.copyOf(preloadedIcons));
    }

    private Map<String, byte[]> preloadIconsAsync(Map<String, IconSpec> icons) {
        MapPlatformContext currentContext = context;
        if (currentContext == null || icons.isEmpty()) {
            return Map.of();
        }
        Map<String, byte[]> loaded = new HashMap<>();
        for (IconSpec spec : icons.values()) {
            if (failedIcons.contains(spec.path())) {
                continue;
            }
            String iconId = DynmapPlatformModule.iconId(spec.key());
            String existingPath = loadedIconPaths.get(iconId);
            if (existingPath != null && existingPath.equals(spec.path())) {
                continue;
            }
            var bytesOpt = currentContext.environment().loadIconBytes(spec.path());
            if (bytesOpt.isPresent()) {
                loaded.put(spec.path(), bytesOpt.get());
            } else {
                failedIcons.add(spec.path());
                if (warnedIcons.add(spec.path())) {
                    currentContext.environment().logger().warning("dynmap: icon image not found for path '" + spec.path() + "'");
                }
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
            if (registerIcons(markerApi, prepared.metadata(), prepared.preloadedIcons())) {
                lastLayerStates.clear();
            }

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
                    boolean usedFallbackIcon = syncMarkerSet(markerApi, set, preparedLayer, prepared.preloadedIcons());
                    if (usedFallbackIcon) {
                        lastLayerStates.remove(id);
                    } else {
                        lastLayerStates.put(id, currentWorldLayers);
                    }
                }
            }
        }
    }

    void disable() {
        closed = true;
        pendingMainPublish.set(null);
        DynmapCommonAPIListener toUnregister;
        synchronized (stateLock) {
            DynmapCommonAPI api = dynmapApi;
            MarkerAPI markerApi = (api != null && api.markerAPIInitialized()) ? api.getMarkerAPI() : null;
            if (markerApi != null) {
                cleanupWithApi(markerApi);
            }
            managedSets.clear();
            createdIcons.clear();
            failedIcons.clear();
            loadedIconPaths.clear();
            cacheEpoch.incrementAndGet();
            preparedLayerCache.clear();
            lastDescriptors.clear();
            lastLayerStates.clear();
            toUnregister = listener;
            listener = null;
        }
        if (toUnregister != null) {
            DynmapCommonAPIListener.unregister(toUnregister);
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

    private boolean syncMarkerSet(MarkerAPI markerApi, MarkerSet set, @Nullable PreparedLayer preparedLayer,
                                  Map<String, byte[]> preloadedIcons) {
        Set<String> keepAreas = new HashSet<>();
        Set<String> keepPoints = new HashSet<>();
        boolean usedFallbackIcon = false;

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
                if (syncPoint(markerApi, set, item, preloadedIcons, keepPoints)) {
                    usedFallbackIcon = true;
                }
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
        return usedFallbackIcon;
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

    private boolean syncPoint(MarkerAPI markerApi, MarkerSet set, PreparedPoint item,
                              Map<String, byte[]> preloadedIcons, Set<String> keepIds) {
        PointMarkerData point = item.point();
        ResolvedIcon resolved = resolveIcon(markerApi, point.icon(), preloadedIcons);
        MarkerIcon icon = resolved.icon();
        if (icon == null) {
            return resolved.fallback();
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
        return resolved.fallback();
    }

    private boolean registerIcons(MarkerAPI markerApi, FrameMetadata metadata, Map<String, byte[]> preloadedIcons) {
        boolean changed = false;
        Set<String> activeIconIds = new HashSet<>();
        for (IconSpec spec : metadata.icons().values()) {
            activeIconIds.add(DynmapPlatformModule.iconId(spec.key()));
        }
        var iconIterator = createdIcons.iterator();
        while (iconIterator.hasNext()) {
            String existingId = iconIterator.next();
            if (!activeIconIds.contains(existingId)) {
                MarkerIcon stale = markerApi.getMarkerIcon(existingId);
                if (stale != null) {
                    stale.deleteIcon();
                }
                iconIterator.remove();
                loadedIconPaths.remove(existingId);
                changed = true;
            }
        }
        for (IconSpec spec : metadata.icons().values()) {
            if (resolveIcon(markerApi, spec, preloadedIcons).mutated()) {
                changed = true;
            }
        }
        return changed;
    }

    private record ResolvedIcon(@Nullable MarkerIcon icon, boolean fallback, boolean mutated) {}

    private ResolvedIcon resolveIcon(MarkerAPI markerApi, IconSpec spec, Map<String, byte[]> preloadedIcons) {
        String iconId = DynmapPlatformModule.iconId(spec.key());
        String loadedPath = loadedIconPaths.get(iconId);
        if (loadedPath != null && loadedPath.equals(spec.path())) {
            MarkerIcon existing = markerApi.getMarkerIcon(iconId);
            if (existing != null) {
                return new ResolvedIcon(existing, false, false);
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
            return new ResolvedIcon(markerApi.getMarkerIcon("default"), true, false);
        }
        MarkerIcon icon = markerApi.getMarkerIcon(iconId);
        if (icon != null) {
            icon.setMarkerIconImage(new ByteArrayInputStream(bytes));
            createdIcons.add(iconId);
        } else {
            icon = markerApi.createMarkerIcon(iconId, spec.key(), new ByteArrayInputStream(bytes));
            if (icon != null) {
                createdIcons.add(iconId);
            }
        }
        if (icon != null) {
            loadedIconPaths.put(iconId, spec.path());
            return new ResolvedIcon(icon, false, true);
        }
        MapPlatformContext currentContext = context;
        if (currentContext != null && warnedIcons.add(iconId)) {
            currentContext.environment().logger().warning("dynmap: failed to create marker icon '" + iconId + "'");
        }
        return new ResolvedIcon(markerApi.getMarkerIcon("default"), true, false);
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
