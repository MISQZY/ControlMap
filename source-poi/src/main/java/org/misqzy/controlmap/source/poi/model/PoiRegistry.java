package org.misqzy.controlmap.source.poi.model;

import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.UnaryOperator;

import org.jspecify.annotations.Nullable;

/**
 * Thread-safe in-memory registry of {@link PoiMarker} instances.
 */
public final class PoiRegistry {
    private final Map<String, PoiMarker> markers = new LinkedHashMap<>();
    private final Map<String, Integer> nextCounters = new HashMap<>();

    public synchronized void load(Collection<PoiMarker> initial) {
        markers.clear();
        nextCounters.clear();
        for (PoiMarker marker : initial) {
            String key = marker.id().toLowerCase(Locale.ROOT);
            markers.put(key, marker);
            recordObservedId(marker.typeId(), key);
        }
    }

    public synchronized List<PoiMarker> all() {
        return List.copyOf(markers.values());
    }

    public synchronized Optional<PoiMarker> find(String id) {
        return Optional.ofNullable(markers.get(id.toLowerCase(Locale.ROOT)));
    }

    public synchronized int countByOwnerAndType(UUID ownerUuid, String typeId) {
        int count = 0;
        for (PoiMarker marker : markers.values()) {
            if (marker.ownerUuid().equals(ownerUuid) && marker.typeId().equalsIgnoreCase(typeId)) {
                count++;
            }
        }
        return count;
    }

    public synchronized PoiMarker create(PoiType type, UUID ownerUuid, String ownerName,
                                         UUID worldUuid, String worldName,
                                         double x, double y, double z,
                                         @Nullable String customName, @Nullable String iconId) {
        return create(type, ownerUuid, ownerName, worldUuid, worldName, x, y, z, customName, null, iconId);
    }

    public synchronized PoiMarker create(PoiType type, UUID ownerUuid, String ownerName,
                                         UUID worldUuid, String worldName,
                                         double x, double y, double z,
                                         @Nullable String customName, @Nullable String description,
                                         @Nullable String iconId) {
        String resolvedIcon = type.resolveIcon(iconId).id();
        String id = nextId(type.id());
        String normalizedName = customName == null || customName.isBlank() ? null : customName.strip();
        String normalizedDesc = description == null || description.isBlank() ? null : description.strip();
        var marker = new PoiMarker(
                id,
                type.id(),
                ownerUuid,
                ownerName,
                worldUuid,
                worldName,
                x,
                y,
                z,
                resolvedIcon,
                normalizedName,
                normalizedDesc,
                Map.of(),
                System.currentTimeMillis()
        );
        markers.put(id.toLowerCase(Locale.ROOT), marker);
        return marker;
    }

    public synchronized Optional<PoiMarker> tryCreate(PoiType type, UUID ownerUuid, String ownerName,
                                                      UUID worldUuid, String worldName,
                                                      double x, double y, double z,
                                                      @Nullable String customName, @Nullable String iconId,
                                                      boolean bypassLimit) {
        return tryCreate(type, ownerUuid, ownerName, worldUuid, worldName, x, y, z, customName, null, iconId, bypassLimit);
    }

    public synchronized Optional<PoiMarker> tryCreate(PoiType type, UUID ownerUuid, String ownerName,
                                                      UUID worldUuid, String worldName,
                                                      double x, double y, double z,
                                                      @Nullable String customName, @Nullable String description,
                                                      @Nullable String iconId, boolean bypassLimit) {
        if (type.maxPerPlayer() > 0 && !bypassLimit && countByOwnerAndType(ownerUuid, type.id()) >= type.maxPerPlayer()) {
            return Optional.empty();
        }
        return Optional.of(create(type, ownerUuid, ownerName, worldUuid, worldName, x, y, z,
                customName, description, iconId));
    }

    public synchronized Optional<PoiMarker> move(String id, UUID worldUuid, String worldName,
                                                 double x, double y, double z) {
        return update(id, current -> current.withPosition(worldUuid, worldName, x, y, z));
    }

    public synchronized Optional<PoiMarker> rename(String id, @Nullable String customName) {
        return update(id, current -> current.withCustomName(customName));
    }

    public synchronized Optional<PoiMarker> setDescription(String id, @Nullable String description) {
        return update(id, current -> current.withDescription(description));
    }

    public synchronized Optional<PoiMarker> setLocale(String id, String locale, @Nullable String value) {
        return update(id, current -> current.withLocale(locale, value));
    }

    public synchronized Optional<PoiMarker> changeIcon(String id, String iconId) {
        return update(id, current -> current.withIcon(iconId));
    }

    private Optional<PoiMarker> update(String id, UnaryOperator<PoiMarker> updater) {
        String key = id.toLowerCase(Locale.ROOT);
        PoiMarker current = markers.get(key);
        if (current == null) {
            return Optional.empty();
        }
        PoiMarker updated = updater.apply(current);
        markers.put(key, updated);
        return Optional.of(updated);
    }

    public synchronized Optional<PoiMarker> delete(String id) {
        return Optional.ofNullable(markers.remove(id.toLowerCase(Locale.ROOT)));
    }

    public synchronized org.misqzy.controlmap.core.module.MarkerTransferCapable.ImportReport mergeAll(
            Collection<PoiMarker> incoming, boolean replaceExisting, int invalidCount) {
        int imported = 0;
        int replaced = 0;
        int skipped = Math.max(0, invalidCount);
        for (PoiMarker marker : incoming) {
            String key = marker.id().toLowerCase(Locale.ROOT);
            if (markers.containsKey(key)) {
                if (replaceExisting) {
                    markers.put(key, marker);
                    recordObservedId(marker.typeId(), key);
                    replaced++;
                } else {
                    skipped++;
                }
            } else {
                markers.put(key, marker);
                recordObservedId(marker.typeId(), key);
                imported++;
            }
        }
        return new org.misqzy.controlmap.core.module.MarkerTransferCapable.ImportReport(imported, replaced, skipped);
    }

    public synchronized boolean refreshOwnerName(UUID ownerUuid, String ownerName) {
        boolean changed = false;
        for (var entry : markers.entrySet()) {
            PoiMarker marker = entry.getValue();
            if (marker.ownerUuid().equals(ownerUuid) && !marker.ownerName().equals(ownerName)) {
                entry.setValue(marker.withOwnerName(ownerName));
                changed = true;
            }
        }
        return changed;
    }

    private void recordObservedId(String typeId, String lowerId) {
        String typeKey = typeId.toLowerCase(Locale.ROOT);
        String prefix = typeKey + "-";
        if (lowerId.startsWith(prefix)) {
            try {
                int num = Integer.parseInt(lowerId.substring(prefix.length()));
                if (num > 0) {
                    nextCounters.merge(typeKey, num + 1, Math::max);
                }
            } catch (NumberFormatException ignored) {
            }
        }
    }

    private String nextId(String typeId) {
        String typeKey = typeId.toLowerCase(Locale.ROOT);
        String prefix = typeKey + "-";
        int index = Math.max(1, nextCounters.getOrDefault(typeKey, 1));
        while (markers.containsKey(prefix + index)) {
            index++;
        }
        nextCounters.put(typeKey, index + 1);
        return prefix + index;
    }
}
