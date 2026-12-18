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
import xyz.jpenilla.squaremap.api.marker.Marker;
import xyz.jpenilla.squaremap.api.marker.MarkerOptions;

final class SquaremapBackend {
    private static final int DEFAULT_ICON_SIZE = 16;

    private final AtomicLong generation = new AtomicLong();
    private final Map<WorldIdentifier, Map<Key, ManagedLayer>> registeredLayers = new HashMap<>();
    private final Map<String, RegisteredIcon> registeredIcons = new ConcurrentHashMap<>();
    private final Map<UUID, WorldIdentifier> worldIdCache = new ConcurrentHashMap<>();
    private final Set<String> warnedIcons = ConcurrentHashMap.newKeySet();
    private volatile @Nullable MapPlatformContext context;
    private @Nullable Listener worldListener;
    private volatile boolean closed;

    void enable(MapPlatformContext context, FrameMetadata metadata) {
        this.context = context;
        synchronized (this) {
            this.closed = false;
        }
        warnedIcons.clear();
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
                        synchronized (SquaremapBackend.this) {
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
        var apiOpt = api();
        if (apiOpt.isEmpty()) {
            return;
        }
        Squaremap api = apiOpt.get();
        boolean wiped = false;
        synchronized (this) {
            for (var entry : registeredLayers.entrySet()) {
                if (entry.getValue().isEmpty()) {
                    continue;
                }
                Optional<MapWorld> worldOpt = api.getWorldIfEnabled(entry.getKey());
                if (worldOpt.isPresent()) {
                    Key sampleKey = entry.getValue().keySet().iterator().next();
                    if (!worldOpt.get().layerRegistry().hasEntry(sampleKey)) {
                        wiped = true;
                        break;
                    }
                }
            }
            if (wiped) {
                registeredLayers.clear();
                registeredIcons.clear();
            }
        }
        if (wiped) {
            generation.incrementAndGet();
        }
    }

    synchronized void publish(RenderFrame frame) {
        if (closed) {
            return;
        }
        var apiOpt = api();
        if (apiOpt.isEmpty()) {
            return;
        }
        Squaremap api = apiOpt.get();
        registerIcons(frame.metadata());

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

        var worldIterator = registeredLayers.entrySet().iterator();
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
            Map<Key, ManagedLayer> providers = registeredLayers.computeIfAbsent(worldId, ignored -> new HashMap<>());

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
    }

    synchronized void disable() {
        closed = true;
        if (worldListener != null) {
            HandlerList.unregisterAll(worldListener);
            worldListener = null;
        }
        api().ifPresent(api -> {
            registeredLayers.forEach((worldId, providers) -> api.getWorldIfEnabled(worldId).ifPresent(mapWorld ->
                    providers.keySet().forEach(key -> unregisterSafely(mapWorld, key))));
            registeredIcons.values().forEach(icon -> {
                if (api.iconRegistry().hasEntry(icon.key())) {
                    api.iconRegistry().unregister(icon.key());
                }
            });
        });
        registeredLayers.clear();
        registeredIcons.clear();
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
        MarkerOptions options = MarkerOptions.builder()
                .strokeColor(new Color(area.lineColor().rgb()))
                .strokeOpacity(area.lineColor().opacity())
                .strokeWeight(area.lineWidth())
                .fillColor(new Color(area.fillColor().rgb()))
                .fillOpacity(area.fillColor().opacity())
                .hoverTooltip(PopupTemplateRenderer.escapeHtml(area.label()))
                .clickTooltip(area.detailHtml())
                .build();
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
            target.put(markerKey(area.id() + "_" + index++), marker);
        }
    }

    private void addPointMarker(Map<Key, Marker> target, PointMarkerData point) {
        RegisteredIcon icon = ensureIcon(point.icon());
        if (icon == null) {
            return;
        }
        int width = point.icon().width() > 0 ? point.icon().width() : icon.defaultWidth();
        int height = point.icon().height() > 0 ? point.icon().height() : icon.defaultHeight();
        double anchorX = point.icon().anchorX() > 0 ? point.icon().anchorX() : width * 0.5;
        double anchorY = point.icon().anchorY() > 0 ? point.icon().anchorY() : height * 0.5;
        Point anchor = Point.of(anchorX, anchorY);
        Point tooltipAnchor = Point.of(0, -anchorY * 0.5);
        var marker = Marker.icon(Point.of(point.x(), point.z()), anchor, tooltipAnchor, icon.key(), width, height);
        marker.markerOptions(MarkerOptions.builder()
                .hoverTooltip(PopupTemplateRenderer.escapeHtml(point.label()))
                .clickTooltip(point.detailHtml())
                .build());
        target.put(markerKey(point.id()), marker);
    }

    private void registerIcons(FrameMetadata metadata) {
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
        var registry = apiOpt.get().iconRegistry();
        RegisteredIcon existing = registeredIcons.get(spec.key());
        if (existing != null && existing.path().equals(spec.path()) && registry.hasEntry(existing.key())) {
            return existing;
        }
        var bytesOpt = currentContext.environment().loadIconBytes(spec.path());
        if (bytesOpt.isEmpty()) {
            if (warnedIcons.add(spec.path())) {
                currentContext.environment().logger().warning("squaremap: icon image not found for path '" + spec.path() + "'");
            }
            return null;
        }
        BufferedImage image;
        try {
            image = ImageIO.read(new ByteArrayInputStream(bytesOpt.get()));
        } catch (IOException exception) {
            if (warnedIcons.add(spec.path())) {
                currentContext.environment().logger().log(Level.WARNING, "squaremap: failed to load icon '" + spec.path() + "'", exception);
            }
            return null;
        }
        if (image == null) {
            if (warnedIcons.add(spec.path())) {
                currentContext.environment().logger().warning("squaremap: could not decode icon image '" + spec.path() + "'");
            }
            return null;
        }
        synchronized (this) {
            if (closed) {
                return null;
            }
            RegisteredIcon doubleCheck = registeredIcons.get(spec.key());
            if (doubleCheck != null && doubleCheck.path().equals(spec.path()) && registry.hasEntry(doubleCheck.key())) {
                return doubleCheck;
            }
            Key key = iconKey(spec.key());
            if (registry.hasEntry(key)) {
                registry.unregister(key);
            }
            registry.register(key, image);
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
            Optional<MapWorld> resolved = api.getWorldIfEnabled(cached);
            if (resolved.isPresent()) {
                return resolved;
            }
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

    static Key markerKey(String markerId) {
        return Key.of("cm_" + SquaremapPlatformModule.sanitize(markerId));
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
