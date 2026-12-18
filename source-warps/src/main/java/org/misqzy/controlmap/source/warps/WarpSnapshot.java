package org.misqzy.controlmap.source.warps;

import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.model.WorldRef;

public record WarpSnapshot(
        String name,
        String provider,
        WorldRef world,
        double x,
        double y,
        double z,
        @Nullable String description
) {
    public WarpSnapshot {
        description = description == null || description.isBlank() ? null : description.strip();
    }
}
