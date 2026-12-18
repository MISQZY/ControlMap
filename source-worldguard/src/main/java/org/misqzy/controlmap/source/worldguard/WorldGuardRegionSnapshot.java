package org.misqzy.controlmap.source.worldguard;

import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.geometry.Footprint;
import org.misqzy.controlmap.core.model.ColorRgba;
import org.misqzy.controlmap.core.model.WorldRef;
import org.misqzy.controlmap.core.util.ColorUtil;

public record WorldGuardRegionSnapshot(
        WorldRef world,
        String id,
        String type,
        int priority,
        int minY,
        int maxY,
        Footprint footprint,
        List<String> owners,
        List<String> members,
        Map<String, String> flags
) {
    public WorldGuardRegionSnapshot {
        owners = owners == null ? List.of() : List.copyOf(owners);
        members = members == null ? List.of() : List.copyOf(members);
        flags = flags == null ? Map.of() : Map.copyOf(flags);
    }

    public boolean isHiddenByFlag() {
        String raw = flags.get(WorldGuardFlags.HIDDEN_FLAG);
        if (raw == null) {
            return false;
        }
        String normalized = raw.strip().toLowerCase(Locale.ROOT);
        return normalized.equals("allow") || normalized.equals("true");
    }

    public @Nullable ColorRgba colorOverride(float defaultOpacity) {
        String raw = flags.get(WorldGuardFlags.COLOR_FLAG);
        if (raw == null) {
            return null;
        }
        String trimmed = raw.strip();
        var embedded = ColorUtil.embeddedOpacity(trimmed);
        if (embedded.isEmpty()) {
            return null;
        }
        int rgb = Integer.parseInt(trimmed.substring(1, 7), 16);
        float opacity = trimmed.length() == 9 ? (float) embedded.getAsDouble() : defaultOpacity;
        return new ColorRgba(rgb, opacity);
    }

    public @Nullable String labelOverride() {
        String raw = flags.get(WorldGuardFlags.LABEL_FLAG);
        return raw == null || raw.isBlank() ? null : raw.strip();
    }
}
