package org.misqzy.controlmap.source.banners;

import java.util.Locale;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.model.WorldRef;

public record BannerMarker(
        String id,
        Kind kind,
        WorldRef world,
        int x,
        int y,
        int z,
        String label,
        @Nullable String description,
        @Nullable String color,
        UUID ownerUuid,
        String ownerName
) {
    public enum Kind {
        BANNER,
        SIGN
    }

    public BannerMarker {
        description = description == null || description.isBlank() ? null : description.strip();
        color = color == null || color.isBlank() ? null : color.strip().toLowerCase(Locale.ROOT);
    }

    public static String blockId(String worldName, int x, int y, int z) {
        String safeWorld = worldName.toLowerCase(Locale.ROOT).replace('.', '_').replace('/', '_');
        return safeWorld + "_" + x + "_" + y + "_" + z;
    }
}
