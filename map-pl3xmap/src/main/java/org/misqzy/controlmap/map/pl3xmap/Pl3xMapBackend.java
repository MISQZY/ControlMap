package org.misqzy.controlmap.map.pl3xmap;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Level;
import javax.imageio.ImageIO;

import net.pl3x.map.core.Pl3xMap;
import net.pl3x.map.core.event.EventHandler;
import net.pl3x.map.core.event.EventListener;
import net.pl3x.map.core.event.server.Pl3xMapEnabledEvent;
import net.pl3x.map.core.event.world.WorldLoadedEvent;
import net.pl3x.map.core.event.world.WorldUnloadedEvent;
import net.pl3x.map.core.image.IconImage;
import net.pl3x.map.core.markers.Point;
import net.pl3x.map.core.markers.Vector;
import net.pl3x.map.core.markers.layer.SimpleLayer;
import net.pl3x.map.core.markers.marker.Marker;
import net.pl3x.map.core.markers.marker.Polyline;
import net.pl3x.map.core.markers.option.Options;
import net.pl3x.map.core.world.World;
import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.geometry.Footprint;
import org.misqzy.controlmap.core.model.AreaMarkerData;
import org.misqzy.controlmap.core.model.FrameMetadata;
import org.misqzy.controlmap.core.model.IconSpec;
import org.misqzy.controlmap.core.model.LayerDescriptor;
import org.misqzy.controlmap.core.model.PointMarkerData;
import org.misqzy.controlmap.core.model.RenderFrame;
import org.misqzy.controlmap.core.model.RenderedLayer;
import org.misqzy.controlmap.core.module.MapPlatformContext;
import org.misqzy.controlmap.core.util.ColorUtil;
import org.misqzy.controlmap.core.util.PopupTemplateRenderer;

final class Pl3xMapBackend {
    private static final int DEFAULT_ICON_SIZE = 16;
    private static final AtomicReference<@Nullable Pl3xMapBackend> ACTIVE_BACKEND = new AtomicReference<>();
    private static final AtomicBoolean STATIC_LISTENER_REGISTERED = new AtomicBoolean();
    private static final LifecycleListener SHARED_LISTENER = new LifecycleListener();

    private final AtomicLong generation = new AtomicLong();
    private final Map<String, Map<String, ManagedLayer>> layersByWorld = new HashMap<>();
    private final Map<String, RegisteredIcon> registeredIcons = new ConcurrentHashMap<>();
    private final Set<String> warnedIcons = ConcurrentHashMap.newKeySet();
    private volatile @Nullable MapPlatformContext context;
    private volatile boolean closed;

    void enable(MapPlatformContext context, FrameMetadata metadata) {
        this.context = context;
        synchronized (this) {
            this.closed = false;
            ACTIVE_BACKEND.set(this);
            registerLifecycleListener();
        }
        warnedIcons.clear();
        scheduleRegisterIcons(metadata);
        generation.incrementAndGet();
    }

    private static void registerLifecycleListener() {
        if (STATIC_LISTENER_REGISTERED.get()) {
            return;
        }
        api().ifPresent(api -> {
            if (STATIC_LISTENER_REGISTERED.compareAndSet(false, true)) {
                try {
                    api.getEventRegistry().register(SHARED_LISTENER);
                } catch (RuntimeException | LinkageError ignored) {
                    STATIC_LISTENER_REGISTERED.set(false);
                }
            }
        });
    }

    private static final class LifecycleListener implements EventListener {
        @EventHandler
        public void onPl3xMapEnabled(Pl3xMapEnabledEvent event) {
            Pl3xMapBackend target = ACTIVE_BACKEND.get();
            if (target == null || target.closed) {
                return;
            }
            target.registeredIcons.clear();
            target.generation.incrementAndGet();
            MapPlatformContext current = target.context;
            if (current != null) {
                current.requestRepublish().run();
            }
        }

        @EventHandler
        public void onWorldLoaded(WorldLoadedEvent event) {
            Pl3xMapBackend target = ACTIVE_BACKEND.get();
            if (target == null || target.closed) {
                return;
            }
            target.generation.incrementAndGet();
            MapPlatformContext current = target.context;
            if (current != null) {
                current.requestRepublish().run();
            }
        }

        @EventHandler
        public void onWorldUnloaded(WorldUnloadedEvent event) {
            Pl3xMapBackend target = ACTIVE_BACKEND.get();
            if (target == null || target.closed) {
                return;
            }
            synchronized (target) {
                target.layersByWorld.remove(event.getWorld().getName());
            }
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
        boolean ready = api().map(Pl3xMap::isEnabled).orElse(false);
        if (ready && !STATIC_LISTENER_REGISTERED.get()) {
            registerLifecycleListener();
        }
        return ready;
    }

    long readinessGeneration() {
        return generation.get();
    }

    synchronized void publish(RenderFrame frame) {
        if (closed) {
            return;
        }
        registerLifecycleListener();
        var apiOpt = api();
        if (apiOpt.isEmpty() || !apiOpt.get().isEnabled()) {
            return;
        }
        Pl3xMap api = apiOpt.get();
        registerIcons(frame.metadata());

        Map<String, World> enabledWorlds = new HashMap<>();
        for (World world : api.getWorldRegistry().values()) {
            if (world.isEnabled()) {
                enabledWorlds.put(world.getName(), world);
            }
        }
        Map<String, Map<String, RenderedLayer>> frameByWorldName = new HashMap<>();
        frame.worlds().forEach((worldRef, layers) -> {
            if (!worldRef.name().isEmpty()) {
                frameByWorldName.put(worldRef.name(), layers);
            }
        });

        Set<String> activeLayerKeys = new HashSet<>();
        for (LayerDescriptor descriptor : frame.metadata().layers()) {
            activeLayerKeys.add(Pl3xMapPlatformModule.layerKey(descriptor.id()));
        }

        var worldIterator = layersByWorld.entrySet().iterator();
        while (worldIterator.hasNext()) {
            var entry = worldIterator.next();
            World world = enabledWorlds.get(entry.getKey());
            if (world == null) {
                worldIterator.remove();
                continue;
            }
            var iterator = entry.getValue().entrySet().iterator();
            while (iterator.hasNext()) {
                var layerEntry = iterator.next();
                if (!activeLayerKeys.contains(layerEntry.getKey())) {
                    unregisterSafely(world, layerEntry.getKey());
                    iterator.remove();
                }
            }
        }

        for (var worldEntry : enabledWorlds.entrySet()) {
            String worldName = worldEntry.getKey();
            World world = worldEntry.getValue();
            Map<String, RenderedLayer> worldLayers = frameByWorldName.getOrDefault(worldName, Map.of());
            Map<String, ManagedLayer> managed = layersByWorld.computeIfAbsent(worldName, ignored -> new HashMap<>());

            for (LayerDescriptor descriptor : frame.metadata().layers()) {
                String key = Pl3xMapPlatformModule.layerKey(descriptor.id());
                ManagedLayer layer = managed.get(key);
                boolean recreated = false;
                if (layer == null || !world.getLayerRegistry().has(key)) {
                    layer = new ManagedLayer(key, descriptor);
                    unregisterSafely(world, key);
                    world.getLayerRegistry().register(layer);
                    managed.put(key, layer);
                    recreated = true;
                } else {
                    layer.updateDescriptor(descriptor);
                }
                RenderedLayer rendered = worldLayers.get(descriptor.id());
                if (recreated || !Objects.equals(layer.lastRendered, rendered)) {
                    layer.setMarkers(buildMarkers(rendered));
                    layer.lastRendered = rendered;
                }
            }
        }
    }

    synchronized void disable() {
        closed = true;
        ACTIVE_BACKEND.compareAndSet(this, null);
        api().ifPresent(api -> {
            layersByWorld.forEach((worldName, layers) -> {
                World world = api.getWorldRegistry().get(worldName);
                if (world != null) {
                    layers.keySet().forEach(key -> unregisterSafely(world, key));
                }
            });
            registeredIcons.values().forEach(icon -> {
                if (api.getIconRegistry().has(icon.key())) {
                    api.getIconRegistry().unregister(icon.key());
                }
            });
        });
        layersByWorld.clear();
        registeredIcons.clear();
    }

    private Collection<Marker<?>> buildMarkers(@Nullable RenderedLayer layer) {
        if (layer == null) {
            return List.of();
        }
        List<Marker<?>> markers = new ArrayList<>();
        layer.areas().forEach((areaId, area) -> addAreaMarkers(markers, area));
        layer.points().forEach((pointId, point) -> addPointMarker(markers, point));
        return List.copyOf(markers);
    }

    static void addAreaMarkers(List<Marker<?>> markers, AreaMarkerData area) {
        Options options = Options.builder()
                .strokeColor(ColorUtil.argb(area.lineColor().rgb(), area.lineColor().opacity()))
                .strokeWeight(area.lineWidth())
                .fillColor(ColorUtil.argb(area.fillColor().rgb(), area.fillColor().opacity()))
                .tooltipContent(PopupTemplateRenderer.escapeHtml(area.label()))
                .popupContent(area.detailHtml())
                .build();
        int index = 0;
        for (Footprint footprint : area.footprints()) {
            List<Point> outline = toPoints(footprint.outline());
            if (outline.size() < 3) {
                continue;
            }
            String baseId = Pl3xMapPlatformModule.sanitize(area.id() + "_" + index++);
            List<Polyline> rings = new ArrayList<>();
            rings.add(Marker.polyline(baseId + "_outer", outline));
            int holeIndex = 0;
            for (List<Footprint.Point> hole : footprint.holes()) {
                List<Point> holePoints = toPoints(hole);
                if (holePoints.size() >= 3) {
                    rings.add(Marker.polyline(baseId + "_hole_" + holeIndex++, holePoints));
                }
            }
            var polygon = Marker.polygon(baseId, rings);
            polygon.setOptions(options);
            markers.add(polygon);
        }
    }

    private void addPointMarker(List<Marker<?>> markers, PointMarkerData point) {
        RegisteredIcon icon = ensureIcon(point.icon());
        if (icon == null) {
            return;
        }
        double width = point.icon().width() > 0 ? point.icon().width() : icon.defaultWidth();
        double height = point.icon().height() > 0 ? point.icon().height() : icon.defaultHeight();
        var marker = Marker.icon(Pl3xMapPlatformModule.sanitize(point.id()),
                Point.of(point.x(), point.z()), icon.key(), width, height);
        if (point.icon().anchorX() > 0 || point.icon().anchorY() > 0) {
            marker.setAnchor(Vector.of(point.icon().anchorX(), point.icon().anchorY()));
        }
        marker.setOptions(Options.builder()
                .tooltipContent(PopupTemplateRenderer.escapeHtml(point.label()))
                .popupContent(point.detailHtml())
                .build());
        markers.add(marker);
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
        var registry = apiOpt.get().getIconRegistry();
        RegisteredIcon existing = registeredIcons.get(spec.key());
        if (existing != null && existing.path().equals(spec.path()) && registry.has(existing.key())) {
            return existing;
        }
        var bytesOpt = currentContext.environment().loadIconBytes(spec.path());
        if (bytesOpt.isEmpty()) {
            if (warnedIcons.add(spec.path())) {
                currentContext.environment().logger().warning("Pl3xMap: icon image not found for path '" + spec.path() + "'");
            }
            return null;
        }
        BufferedImage image;
        try {
            image = ImageIO.read(new ByteArrayInputStream(bytesOpt.get()));
        } catch (IOException exception) {
            if (warnedIcons.add(spec.path())) {
                currentContext.environment().logger().log(Level.WARNING, "Pl3xMap: failed to load icon '" + spec.path() + "'", exception);
            }
            return null;
        }
        if (image == null) {
            if (warnedIcons.add(spec.path())) {
                currentContext.environment().logger().warning("Pl3xMap: could not decode icon image '" + spec.path() + "'");
            }
            return null;
        }
        synchronized (this) {
            if (closed) {
                return null;
            }
            RegisteredIcon doubleCheck = registeredIcons.get(spec.key());
            if (doubleCheck != null && doubleCheck.path().equals(spec.path()) && registry.has(doubleCheck.key())) {
                return doubleCheck;
            }
            String key = Pl3xMapPlatformModule.iconKey(spec.key());
            if (registry.has(key)) {
                registry.unregister(key);
            }
            registry.register(new IconImage(key, image, "png"));
            int width = image.getWidth() > 0 ? image.getWidth() : DEFAULT_ICON_SIZE;
            int height = image.getHeight() > 0 ? image.getHeight() : DEFAULT_ICON_SIZE;
            var registered = new RegisteredIcon(key, spec.path(), width, height);
            registeredIcons.put(spec.key(), registered);
            return registered;
        }
    }

    private static void unregisterSafely(World world, String key) {
        if (world.getLayerRegistry().has(key)) {
            world.getLayerRegistry().unregister(key);
        }
    }

    private static Optional<Pl3xMap> api() {
        try {
            return Optional.ofNullable(Pl3xMap.api());
        } catch (IllegalStateException | LinkageError exception) {
            return Optional.empty();
        }
    }

    private static List<Point> toPoints(List<Footprint.Point> ring) {
        return ring.stream().map(point -> Point.of(point.x(), point.z())).toList();
    }

    private record RegisteredIcon(String key, String path, int defaultWidth, int defaultHeight) {}

    private static final class ManagedLayer extends SimpleLayer {
        private final AtomicReference<String> labelRef;
        private volatile Collection<Marker<?>> markers = List.of();
        private @Nullable RenderedLayer lastRendered;

        private ManagedLayer(String key, LayerDescriptor descriptor) {
            this(key, new AtomicReference<>(descriptor.name()), descriptor);
        }

        private ManagedLayer(String key, AtomicReference<String> labelRef, LayerDescriptor descriptor) {
            super(key, labelRef::get);
            this.labelRef = labelRef;
            updateDescriptor(descriptor);
        }

        private void updateDescriptor(LayerDescriptor descriptor) {
            this.labelRef.set(descriptor.name());
            setPriority(descriptor.sorting());
            setZIndex(descriptor.renderOrder());
            setDefaultHidden(descriptor.hiddenByDefault());
            setShowControls(true);
        }

        private void setMarkers(Collection<Marker<?>> markers) {
            this.markers = markers;
        }

        @Override
        public Collection<Marker<?>> getMarkers() {
            return markers;
        }
    }
}
