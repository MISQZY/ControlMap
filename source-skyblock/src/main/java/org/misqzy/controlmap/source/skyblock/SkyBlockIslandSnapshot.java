package org.misqzy.controlmap.source.skyblock;

import java.util.List;

import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.model.WorldRef;

public record SkyBlockIslandSnapshot(
        String id,
        String provider,
        WorldRef world,
        String name,
        String owner,
        List<String> members,
        double minX,
        double minZ,
        double maxX,
        double maxZ,
        double centerX,
        double centerY,
        double centerZ,
        @Nullable String level,
        @Nullable String worth
) {
    public SkyBlockIslandSnapshot {
        if (!Double.isFinite(minX) || !Double.isFinite(minZ) || !Double.isFinite(maxX) || !Double.isFinite(maxZ)
                || !Double.isFinite(centerX) || !Double.isFinite(centerY) || !Double.isFinite(centerZ)) {
            throw new IllegalArgumentException("SkyBlock island coordinates must be finite");
        }
        members = members == null ? List.of() : List.copyOf(members);
        level = level == null || level.isBlank() ? null : level.strip();
        worth = worth == null || worth.isBlank() ? null : worth.strip();
    }
}
