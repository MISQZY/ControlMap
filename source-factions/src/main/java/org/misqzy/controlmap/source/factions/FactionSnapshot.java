package org.misqzy.controlmap.source.factions;

import java.util.Map;
import java.util.Set;

import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.geometry.Cell;
import org.misqzy.controlmap.core.model.ReferencePoint;
import org.misqzy.controlmap.core.model.WorldRef;

public record FactionSnapshot(
        String id,
        String tag,
        @Nullable String description,
        @Nullable String leader,
        Kind kind,
        int memberCount,
        int totalChunks,
        int power,
        int powerMax,
        Map<WorldRef, Set<Cell>> chunksByWorld,
        Map<WorldRef, ReferencePoint> homeByWorld
) {
    public enum Kind { NORMAL, SAFEZONE, WARZONE }

    public FactionSnapshot {
        tag = tag.strip();
        description = description == null || description.isBlank() ? null : description.strip();
        leader = leader == null || leader.isBlank() ? null : leader.strip();
        memberCount = Math.max(0, memberCount);
        totalChunks = Math.max(0, totalChunks);
        chunksByWorld = Map.copyOf(chunksByWorld);
        homeByWorld = Map.copyOf(homeByWorld);
    }
}
