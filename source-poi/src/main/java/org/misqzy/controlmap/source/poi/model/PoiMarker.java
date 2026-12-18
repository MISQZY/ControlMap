package org.misqzy.controlmap.source.poi.model;

import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

public record PoiMarker(
        String id,
        String typeId,
        UUID ownerUuid,
        String ownerName,
        UUID worldUuid,
        String worldName,
        double x,
        double y,
        double z,
        String iconId,
        @Nullable String customName,
        @Nullable String description,
        Map<String, String> locales,
        long createdAt
) {
    public PoiMarker(
            String id,
            String typeId,
            UUID ownerUuid,
            String ownerName,
            UUID worldUuid,
            String worldName,
            double x,
            double y,
            double z,
            String iconId,
            @Nullable String customName,
            Map<String, String> locales,
            long createdAt
    ) {
        this(id, typeId, ownerUuid, ownerName, worldUuid, worldName, x, y, z, iconId, customName, null, locales, createdAt);
    }

    public PoiMarker {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(typeId, "typeId");
        Objects.requireNonNull(ownerUuid, "ownerUuid");
        Objects.requireNonNull(ownerName, "ownerName");
        Objects.requireNonNull(worldUuid, "worldUuid");
        Objects.requireNonNull(worldName, "worldName");
        Objects.requireNonNull(iconId, "iconId");
        Objects.requireNonNull(locales, "locales");

        if (id.isBlank()) {
            throw new IllegalArgumentException("POI marker id cannot be blank");
        }
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
            throw new IllegalArgumentException("POI marker coordinates must be finite");
        }
        if (customName != null && customName.isBlank()) {
            customName = null;
        }
        if (description != null && description.isBlank()) {
            description = null;
        }
        locales = Map.copyOf(new TreeMap<>(locales));
    }

    public PoiMarker withPosition(UUID nextWorldUuid, String nextWorldName, double nextX, double nextY, double nextZ) {
        return new PoiMarker(id, typeId, ownerUuid, ownerName, nextWorldUuid, nextWorldName,
                nextX, nextY, nextZ, iconId, customName, description, locales, createdAt);
    }

    public PoiMarker withCustomName(@Nullable String nextCustomName) {
        String normalized = nextCustomName == null || nextCustomName.isBlank() ? null : nextCustomName.strip();
        return new PoiMarker(id, typeId, ownerUuid, ownerName, worldUuid, worldName,
                x, y, z, iconId, normalized, description, locales, createdAt);
    }

    public PoiMarker withDescription(@Nullable String nextDescription) {
        String normalized = nextDescription == null || nextDescription.isBlank() ? null : nextDescription.strip();
        return new PoiMarker(id, typeId, ownerUuid, ownerName, worldUuid, worldName,
                x, y, z, iconId, customName, normalized, locales, createdAt);
    }

    public PoiMarker withLocale(String locale, @Nullable String value) {
        String normalizedLocale = PoiType.normalizeLocale(locale);
        var updated = new TreeMap<>(locales);
        if (value == null || value.isBlank()) {
            updated.remove(normalizedLocale);
        } else {
            updated.put(normalizedLocale, value.strip());
        }
        return new PoiMarker(id, typeId, ownerUuid, ownerName, worldUuid, worldName,
                x, y, z, iconId, customName, description, updated, createdAt);
    }

    public PoiMarker withIcon(String nextIconId) {
        return new PoiMarker(id, typeId, ownerUuid, ownerName, worldUuid, worldName,
                x, y, z, nextIconId, customName, description, locales, createdAt);
    }

    public PoiMarker withOwnerName(String nextOwnerName) {
        return ownerName.equals(nextOwnerName)
                ? this
                : new PoiMarker(id, typeId, ownerUuid, nextOwnerName, worldUuid, worldName,
                x, y, z, iconId, customName, description, locales, createdAt);
    }

    public String effectiveDefaultName(PoiType type) {
        return customName != null ? customName : type.defaultName();
    }

    public String effectiveLocaleName(PoiType type, String locale) {
        String markerLocale = PoiType.lookupLocale(locales, locale);
        if (markerLocale != null) {
            return markerLocale;
        }
        if (customName != null) {
            return customName;
        }
        String typeLocale = type.findLocaleName(locale);
        return typeLocale != null ? typeLocale : type.defaultName();
    }

    public static String formatCoord(double value) {
        return String.format(Locale.ROOT, "%.1f", value);
    }
}
