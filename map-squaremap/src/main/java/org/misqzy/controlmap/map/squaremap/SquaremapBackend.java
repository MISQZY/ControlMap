package org.misqzy.controlmap.map.squaremap;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;
import javax.imageio.ImageIO;

import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.event.world.WorldUnloadEvent;
import org.bukkit.plugin.Plugin;
import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.geometry.Footprint;
import org.misqzy.controlmap.core.model.AreaMarkerData;
import org.misqzy.controlmap.core.model.FrameMetadata;
import org.misqzy.controlmap.core.model.IconSpec;
import org.misqzy.controlmap.core.model.LayerDescriptor;
import org.misqzy.controlmap.core.model.PointMarkerData;
import org.misqzy.controlmap.core.model.RenderFrame;
import org.misqzy.controlmap.core.model.RenderedLayer;
import org.misqzy.controlmap.core.model.WorldRef;
import org.misqzy.controlmap.core.module.MapPlatformContext;
import org.misqzy.controlmap.core.util.PopupTemplateRenderer;
import xyz.jpenilla.squaremap.api.BukkitAdapter;
import xyz.jpenilla.squaremap.api.Key;
import xyz.jpenilla.squaremap.api.MapWorld;
import xyz.jpenilla.squaremap.api.Point;
import xyz.jpenilla.squaremap.api.SimpleLayerProvider;
import xyz.jpenilla.squaremap.api.Squaremap;
import xyz.jpenilla.squaremap.api.SquaremapProvider;
import xyz.jpenilla.squaremap.api.WorldIdentifier;
import xyz.jpenilla.squaremap.api.marker.Icon;
import xyz.jpenilla.squaremap.api.marker.Marker;
import xyz.jpenilla.squaremap.api.marker.MarkerOptions;

final class SquaremapBackend {
    private static final int DEFAULT_ICON_SIZE = 16;
    private static final long RELOAD_CHECK_INTERVAL_NANOS = 1_000_000_000L;

    private final Object publishLock = new Object();
    private final Object stateLock = new Object();
    private final AtomicLong generation = new AtomicLong();
    private final AtomicLong lastReloadCheckNanos = new AtomicLong();
    private final Map<WorldIdentifier, Map<Key, ManagedLayer>> registeredLayers = new HashMap<>();
    private final Map<String, RegisteredIcon> registeredIcons = new ConcurrentHashMap<>();
    private final Set<String> failedIcons = ConcurrentHashMap.newKeySet();
    private final Map<UUID, WorldIdentifier> worldIdCache = new ConcurrentHashMap<>();
    private final Set<String> warnedIcons = ConcurrentHashMap.newKeySet();
    private volatile @Nullable MapPlatformContext context;
    private @Nullable Listener worldListener;
    private volatile boolean closed;

    void enable(MapPlatformContext context, FrameMetadata metadata) {
        this.context = context;
        synchronized (publishLock) {
            this.closed = false;
        }
        warnedIcons.clear();
        failedIcons.clear();
        refreshWorldIdCache();
        registerWorldListener(context);
        scheduleRegisterIcons(metadata);
        generation.incrementAndGet();
    }

    private void registerWorldListener(MapPlatformContext ctx) {
        if (worldListener != null) {
            return;
        }
        if (ctx.environment().pluginHandle() instanceof Plugin plugin && plugin.getServer() != null) {
            Listener listener = new Listener() {
                @EventHandler(priority = EventPriority.MONITOR)
                public void onWorldLoad(WorldLoadEvent event) {
                    World world = event.getWorld();
                    try {
                        worldIdCache.put(world.getUID(), BukkitAdapter.worldIdentifier(world));
                    } catch (RuntimeException | LinkageError ignored) {
                    }
                    generation.incrementAndGet();
                    ctx.requestRepublish().run();
                }

                @EventHandler(priority = EventPriority.MONITOR)
                public void onWorldUnload(WorldUnloadEvent event) {
                    WorldIdentifier removed = worldIdCache.remove(event.getWorld().getUID());
                    if (removed != null) {
                        synchronized (stateLock) {
                            registeredLayers.remove(removed);
                        }
                    }
                }
            };
            plugin.getServer().getPluginManager().registerEvents(listener, plugin);
            this.worldListener = listener;
        }
    }

    private void refreshWorldIdCache() {
        try {
            for (World world : Bukkit.getWorlds()) {
                worldIdCache.put(world.getUID(), BukkitAdapter.worldIdentifier(world));
            }
        } catch (RuntimeException | LinkageError ignored) {
            // Safe fallback when running outside a live Bukkit server (e.g. unit tests).
        }
    }

    void updateMetadata(FrameMetadata metadata) {
        warnedIcons.clear();
        failedIcons.clear();
        scheduleRegisterIcons(metadata);
    }

    private void scheduleRegisterIcons(FrameMetadata metadata) {
        MapPlatformContext current = context;
        if (current != null) {
            current.environment().runAsync(() -> {
                if (!closed) {
                    registerIcons(metadata);
                }
            });
        } else {
            registerIcons(metadata);
        }
    }

    boolean isReady() {
        return api().isPresent();
    }

    long readinessGeneration() {
        detectExternalReload();
        return generation.get();
    }

    private void detectExternalReload() {
        if (closed) {
            return;
        }
        long now = System.nanoTime();
        long prev = lastReloadCheckNanos.get();
        if (now - prev < RELOAD_CHECK_INTERVAL_NANOS || !lastReloadCheckNanos.compareAndSet(prev, now)) {
            return;
        }
        var apiOpt = api();
        if (apiOpt.isEmpty()) {
            return;
        }
        Squaremap api = apiOpt.get();
        Map<WorldIdentifier, Key> samples = new HashMap<>();
        synchronized (stateLock) {
            for (var entry : registeredLayers.entrySet()) {
                if (!entry.getValue().isEmpty()) {
                    samples.put(entry.getKey(), entry.getValue().keySet().iterator().next());
                }
            }
        }
        boolean wiped = false;
        for (var entry : samples.entrySet()) {
            Optional<MapWorld> worldOpt = api.getWorldIfEnabled(entry.getKey());
            if (worldOpt.isPresent() && !worldOpt.get().layerRegistry().hasEntry(entry.getValue())) {
                wiped = true;
                break;
            }
        }
        if (wiped) {
            synchronized (stateLock) {
                registeredLayers.clear();
            }
            registeredIcons.clear();
            failedIcons.clear();
            generation.incrementAndGet();
        }
    }

    void publish(RenderFrame frame) {
        if (closed) {
            return;
        }
        var apiOpt = api();
        if (apiOpt.isEmpty()) {
            return;
        }
        Squaremap api = apiOpt.get();
        // Perform icon disk I/O & ImageIO decoding outside any stateLock used by main-thread listeners.
        registerIcons(frame.metadata());

        synchronized (publishLock) {
            if (closed) {
                return;
            }
            Map<WorldIdentifier, MapWorld> targetWorlds = new HashMap<>();
            Map<WorldIdentifier, Map<String, RenderedLayer>> layersByWorldId = new HashMap<>();
            frame.worlds().forEach((worldRef, layers) -> resolveMapWorld(api, worldRef).ifPresent(mapWorld -> {
                targetWorlds.put(mapWorld.identifier(), mapWorld);
                layersByWorldId.put(mapWorld.identifier(), layers);
            }));
            for (MapWorld mapWorld : api.mapWorlds()) {
                targetWorlds.putIfAbsent(mapWorld.identifier(), mapWorld);
            }

            Set<Key> activeLayerKeys = new HashSet<>();
            for (LayerDescriptor descriptor : frame.metadata().layers()) {
                activeLayerKeys.add(layerKey(descriptor.id()));
            }

            Map<WorldIdentifier, Map<Key, ManagedLayer>> workingLayers;
            synchronized (stateLock) {
                workingLayers = new HashMap<>(registeredLayers);
            }

            var worldIterator = workingLayers.entrySet().iterator();
            while (worldIterator.hasNext()) {
                var entry = worldIterator.next();
                MapWorld mapWorld = targetWorlds.get(entry.getKey());
                if (mapWorld == null) {
                    worldIterator.remove();
                    continue;
                }
                var iterator = entry.getValue().entrySet().iterator();
                while (iterator.hasNext()) {
                    var layerEntry = iterator.next();
                    if (!activeLayerKeys.contains(layerEntry.getKey())) {
                        unregisterSafely(mapWorld, layerEntry.getKey());
                        iterator.remove();
                    }
                }
            }

            for (var worldEntry : targetWorlds.entrySet()) {
                WorldIdentifier worldId = worldEntry.getKey();
                MapWorld mapWorld = worldEntry.getValue();
                Map<String, RenderedLayer> worldLayers = layersByWorldId.getOrDefault(worldId, Map.of());
                Map<Key, ManagedLayer> providers = workingLayers.computeIfAbsent(worldId, ignored -> new HashMap<>());

                for (LayerDescriptor descriptor : frame.metadata().layers()) {
                    Key key = layerKey(descriptor.id());
                    ManagedLayer managed = providers.get(key);
                    boolean recreated = false;
                    if (managed == null || !managed.descriptor.equals(descriptor) || !mapWorld.layerRegistry().hasEntry(key)) {
                        SimpleLayerProvider provider = SimpleLayerProvider.builder(descriptor.name())
                                .showControls(true)
                                .defaultHidden(descriptor.hiddenByDefault())
                                .layerPriority(descriptor.sorting())
                                .zIndex(descriptor.renderOrder())
                                .build();
                        unregisterSafely(mapWorld, key);
                        mapWorld.layerRegistry().register(key, provider);
                        managed = new ManagedLayer(descriptor, provider);
                        providers.put(key, managed);
                        recreated = true;
                    }
                    RenderedLayer rendered = worldLayers.get(descriptor.id());
                    if (recreated || !Objects.equals(managed.lastRendered, rendered)) {
                        syncLayer(managed.provider, rendered);
                        managed.lastRendered = rendered;
                    }
                }
            }

            synchronized (stateLock) {
                registeredLayers.clear();
                registeredLayers.putAll(workingLayers);
            }
        }
    }

    void disable() {
        closed = true;
        if (worldListener != null) {
            HandlerList.unregisterAll(worldListener);
            worldListener = null;
        }
        synchronized (publishLock) {
            Map<WorldIdentifier, Map<Key, ManagedLayer>> snapshot;
            synchronized (stateLock) {
                snapshot = new HashMap<>(registeredLayers);
                registeredLayers.clear();
            }
            api().ifPresent(api -> {
                snapshot.forEach((worldId, providers) -> api.getWorldIfEnabled(worldId).ifPresent(mapWorld ->
                        providers.keySet().forEach(key -> unregisterSafely(mapWorld, key))));
                registeredIcons.values().forEach(icon -> {
                    if (api.iconRegistry().hasEntry(icon.key())) {
                        api.iconRegistry().unregister(icon.key());
                    }
                });
            });
            registeredIcons.clear();
            failedIcons.clear();
        }
    }

    void syncLayer(SimpleLayerProvider provider, @Nullable RenderedLayer layer) {
        Map<Key, Marker> nextMarkers = new LinkedHashMap<>();
        if (layer != null) {
            layer.areas().forEach((areaId, area) -> addAreaMarkers(nextMarkers, area));
            layer.points().forEach((pointId, point) -> addPointMarker(nextMarkers, point));
        }
        nextMarkers.forEach(provider::addMarker);
        for (Key existing : List.copyOf(provider.registeredMarkers().keySet())) {
            if (!nextMarkers.containsKey(existing)) {
                provider.removeMarker(existing);
            }
        }
    }

    private void addAreaMarkers(Map<Key, Marker> target, AreaMarkerData area) {
        boolean hasStroke = area.lineWidth() > 0 && area.lineColor().opacity() > 0.0f;
        boolean hasFill = area.fillColor().opacity() > 0.0f;
        MarkerOptions.Builder opts = MarkerOptions.builder()
                .stroke(hasStroke)
                .strokeColor(new Color(area.lineColor().rgb()))
                .strokeOpacity(area.lineColor().opacity())
                .strokeWeight(area.lineWidth())
                .fill(hasFill)
                .fillColor(new Color(area.fillColor().rgb()))
                .fillOpacity(area.fillColor().opacity());
        if (!area.label().isBlank()) {
            opts.hoverTooltip(PopupTemplateRenderer.escapeHtml(area.label()));
        }
        if (!area.detailHtml().isBlank()) {
            opts.clickTooltip(area.detailHtml());
        }
        MarkerOptions options = opts.build();
        int index = 0;
        for (Footprint footprint : area.footprints()) {
            List<Point> outline = toPoints(footprint.outline());
            if (outline.size() < 3) {
                continue;
            }
            List<List<Point>> holes = footprint.holes().stream()
                    .map(SquaremapBackend::toPoints)
                    .filter(ring -> ring.size() >= 3)
                    .toList();
            Marker marker = holes.isEmpty()
                    ? Marker.polygon(outline)
                    : Marker.polygon(outline, holes);
            marker.markerOptions(options);
            target.put(areaMarkerKey(area.id() + "_" + index++), marker);
        }
    }

    private void addPointMarker(Map<Key, Marker> target, PointMarkerData point) {
        RegisteredIcon icon = ensureIcon(point.icon());
        if (icon == null) {
            return;
        }
        Icon marker = buildIconMarker(point, icon.key(), icon.defaultWidth(), icon.defaultHeight());
        target.put(pointMarkerKey(point.id()), marker);
    }

    static Icon buildIconMarker(PointMarkerData point, Key iconKey, int defaultWidth, int defaultHeight) {
        int width = point.icon().width() > 0 ? point.icon().width() : defaultWidth;
        int height = point.icon().height() > 0 ? point.icon().height() : defaultHeight;
        double anchorX = point.icon().anchorX() > 0 ? point.icon().anchorX() : width * 0.5;
        double anchorY = point.icon().anchorY() > 0 ? point.icon().anchorY() : height * 0.5;
        Point anchor = Point.of(anchorX, anchorY);
        Point tooltipAnchor = Point.of(0, -anchorY * 0.5);
        // squaremap's Marker.icon signature is (point, tooltipAnchor, anchor, image, sizeX, sizeZ).
        Icon marker = Marker.icon(Point.of(point.x(), point.z()), tooltipAnchor, anchor, iconKey, width, height);
        MarkerOptions.Builder opts = MarkerOptions.builder();
        if (!point.label().isBlank()) {
            opts.hoverTooltip(PopupTemplateRenderer.escapeHtml(point.label()));
        }
        if (!point.detailHtml().isBlank()) {
            opts.clickTooltip(point.detailHtml());
        }
        marker.markerOptions(opts.build());
        return marker;
    }

    private void registerIcons(FrameMetadata metadata) {
        Set<String> activeKeys = metadata.icons().keySet();
        api().ifPresent(api -> {
            var registry = api.iconRegistry();
            var it = registeredIcons.entrySet().iterator();
            while (it.hasNext()) {
                var entry = it.next();
                if (!activeKeys.contains(entry.getKey())) {
                    if (registry.hasEntry(entry.getValue().key())) {
                        registry.unregister(entry.getValue().key());
                    }
                    it.remove();
                }
            }
        });
        for (IconSpec spec : metadata.icons().values()) {
            ensureIcon(spec);
        }
    }

    private @Nullable RegisteredIcon ensureIcon(IconSpec spec) {
        MapPlatformContext currentContext = context;
        var apiOpt = api();
        if (closed || apiOpt.isEmpty() || currentContext == null) {
            return null;
        }
        if (failedIcons.contains(spec.path())) {
            return null;
        }
        var registry = apiOpt.get().iconRegistry();
        RegisteredIcon existing = registeredIcons.get(spec.key());
        if (existing != null && existing.path().equals(spec.path()) && registry.hasEntry(existing.key())) {
            return existing;
        }
        var bytesOpt = currentContext.environment().loadIconBytes(spec.path());
        if (bytesOpt.isEmpty()) {
            failedIcons.add(spec.path());
            if (warnedIcons.add(spec.path())) {
                currentContext.environment().logger().warning("squaremap: icon image not found for path '" + spec.path() + "'");
            }
            return null;
        }
        BufferedImage image;
        try {
            image = ImageIO.read(new ByteArrayInputStream(bytesOpt.get()));
        } catch (IOException exception) {
            failedIcons.add(spec.path());
            if (warnedIcons.add(spec.path())) {
                currentContext.environment().logger().log(Level.WARNING, "squaremap: failed to load icon '" + spec.path() + "'", exception);
            }
            return null;
        }
        if (image == null) {
            failedIcons.add(spec.path());
            if (warnedIcons.add(spec.path())) {
                currentContext.environment().logger().warning("squaremap: could not decode icon image '" + spec.path() + "'");
            }
            return null;
        }
        synchronized (publishLock) {
            if (closed) {
                return null;
            }
            RegisteredIcon doubleCheck = registeredIcons.get(spec.key());
            if (doubleCheck != null && doubleCheck.path().equals(spec.path()) && registry.hasEntry(doubleCheck.key())) {
                return doubleCheck;
            }
            Key key = iconKey(spec.key());
            try {
                if (registry.hasEntry(key)) {
                    registry.unregister(key);
                }
                registry.register(key, image);
            } catch (RuntimeException exception) {
                failedIcons.add(spec.path());
                if (warnedIcons.add(spec.path())) {
                    currentContext.environment().logger().log(Level.WARNING, "squaremap: could not register icon '" + spec.key() + "'", exception);
                }
                return null;
            }
            int width = image.getWidth() > 0 ? image.getWidth() : DEFAULT_ICON_SIZE;
            int height = image.getHeight() > 0 ? image.getHeight() : DEFAULT_ICON_SIZE;
            var registered = new RegisteredIcon(key, spec.path(), width, height);
            registeredIcons.put(spec.key(), registered);
            return registered;
        }
    }

    private Optional<MapWorld> resolveMapWorld(Squaremap api, WorldRef worldRef) {
        WorldIdentifier cached = worldIdCache.get(worldRef.id());
        if (cached != null) {
            return api.getWorldIfEnabled(cached);
        }
        return api.mapWorlds().stream()
                .filter(w -> w.identifier().value().equalsIgnoreCase(worldRef.name())
                        || w.identifier().asString().equalsIgnoreCase(worldRef.name()))
                .findFirst();
    }

    private static void unregisterSafely(MapWorld world, Key key) {
        if (world.layerRegistry().hasEntry(key)) {
            world.layerRegistry().unregister(key);
        }
    }

    private static Optional<Squaremap> api() {
        try {
            return Optional.of(SquaremapProvider.get());
        } catch (IllegalStateException | LinkageError exception) {
            return Optional.empty();
        }
    }

    private static List<Point> toPoints(List<Footprint.Point> ring) {
        return ring.stream().map(point -> Point.of(point.x(), point.z())).toList();
    }

    static Key layerKey(String layerId) {
        return Key.of("controlmap_layer_" + SquaremapPlatformModule.sanitize(layerId));
    }

    static Key iconKey(String iconKey) {
        return Key.of("controlmap_icon_" + SquaremapPlatformModule.sanitize(iconKey));
    }

    static Key areaMarkerKey(String markerId) {
        return Key.of("cm_a_" + SquaremapPlatformModule.sanitize(markerId));
    }

    static Key pointMarkerKey(String markerId) {
        return Key.of("cm_p_" + SquaremapPlatformModule.sanitize(markerId));
    }

    private record RegisteredIcon(Key key, String path, int defaultWidth, int defaultHeight) {}

    private static final class ManagedLayer {
        private final LayerDescriptor descriptor;
        private final SimpleLayerProvider provider;
        private @Nullable RenderedLayer lastRendered;

        private ManagedLayer(LayerDescriptor descriptor, SimpleLayerProvider provider) {
            this.descriptor = descriptor;
            this.provider = provider;
        }
    }
}
