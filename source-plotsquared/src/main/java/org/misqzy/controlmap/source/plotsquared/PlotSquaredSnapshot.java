package org.misqzy.controlmap.source.plotsquared;

import java.util.List;

import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.geometry.Footprint;
import org.misqzy.controlmap.core.model.WorldRef;

public record PlotSquaredSnapshot(
        String id,
        String plotId,
        WorldRef world,
        @Nullable String alias,
        String owner,
        List<String> trusted,
        List<Footprint> footprints
) {
    public PlotSquaredSnapshot {
        alias = alias == null || alias.isBlank() ? null : alias.strip();
        owner = owner == null || owner.isBlank() ? "Unowned" : owner.strip();
        trusted = trusted == null ? List.of() : List.copyOf(trusted);
        footprints = footprints == null ? List.of() : List.copyOf(footprints);
    }

    public String displayName() {
        return alias != null ? alias : owner + " (" + plotId + ")";
    }
}
