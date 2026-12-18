package org.misqzy.controlmap.source.lands;

import java.util.Map;
import java.util.Set;

import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.geometry.Cell;
import org.misqzy.controlmap.core.model.ReferencePoint;
import org.misqzy.controlmap.core.model.WorldRef;

public record LandSnapshot(
        String id,
        String name,
        String owner,
        @Nullable String nation,
        int memberCount,
        int totalChunks,
        double balance,
        Map<WorldRef, Set<Cell>> chunksByWorld,
        Map<WorldRef, ReferencePoint> spawnByWorld
) {
    public LandSnapshot {
        name = name.strip();
        owner = owner == null || owner.isBlank() ? "Unknown" : owner.strip();
        nation = nation == null || nation.isBlank() ? null : nation.strip();
        memberCount = Math.max(0, memberCount);
        totalChunks = Math.max(0, totalChunks);
        balance = Double.isFinite(balance) ? balance : 0.0;
        chunksByWorld = Map.copyOf(chunksByWorld);
        spawnByWorld = Map.copyOf(spawnByWorld);
    }
}
