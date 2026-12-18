package org.misqzy.controlmap.map.bluemap;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.UUID;

import de.bluecolored.bluemap.api.BlueMapAPI;
import de.bluecolored.bluemap.api.markers.MarkerSet;

/**
 * Publishes rendered BlueMap {@link MarkerSet}s across all maps for each world UUID.
 */
public final class BlueMapPublisher {
    private static final String SET_PREFIX = "control-map.";
    private volatile Map<String, MarkerSet> emptyLayerSets = Map.of();
    private Map<Map<String, MarkerSet>, Map<String, MarkerSet>> attached = new IdentityHashMap<>();
    private boolean closed;

    public void setEmptyLayerSets(Map<String, MarkerSet> emptyLayerSets) {
        this.emptyLayerSets = Map.copyOf(emptyLayerSets);
    }

    public void publish(Map<UUID, Map<String, MarkerSet>> frame) {
        var defaults = emptyLayerSets;
        Map<Map<String, MarkerSet>, Map<String, MarkerSet>> next = new IdentityHashMap<>();
        BlueMapAPI.getInstance().ifPresent(api -> {
            Map<String, Map<String, MarkerSet>> layersByMapId = new HashMap<>();
            frame.forEach((worldId, layers) -> api.getWorld(worldId).ifPresent(world -> {
                var merged = new HashMap<>(defaults);
                merged.putAll(layers);
                world.getMaps().forEach(map -> layersByMapId.put(map.getId(), merged));
            }));
            api.getMaps().forEach(map -> next.put(map.getMarkerSets(), layersByMapId.getOrDefault(map.getId(), defaults)));
        });
        synchronized (this) {
            if (!closed) {
                apply(next);
            }
        }
    }

    private void apply(Map<Map<String, MarkerSet>, Map<String, MarkerSet>> next) {
        attached.forEach((sets, layers) -> {
            var remaining = next.getOrDefault(sets, Map.of());
            layers.forEach((layerId, set) -> {
                if (!remaining.containsKey(layerId)) {
                    sets.computeIfPresent(setId(layerId), (id, current) -> current == set ? null : current);
                }
            });
        });
        next.forEach((sets, layers) -> layers.forEach((layerId, set) -> {
            String id = setId(layerId);
            if (sets.get(id) != set) {
                sets.put(id, set);
            }
        }));
        attached = next;
    }

    public synchronized void open() {
        closed = false;
    }

    public synchronized void close() {
        closed = true;
        apply(Map.of());
    }

    public static String setId(String layerId) {
        return SET_PREFIX + layerId;
    }
}
