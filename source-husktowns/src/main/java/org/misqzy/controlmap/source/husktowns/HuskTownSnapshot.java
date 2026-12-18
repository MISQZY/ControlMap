package org.misqzy.controlmap.source.husktowns;

import java.util.Map;
import java.util.Set;

import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.geometry.Cell;
import org.misqzy.controlmap.core.model.ReferencePoint;
import org.misqzy.controlmap.core.model.WorldRef;

public record HuskTownSnapshot(
        String id,
        String name,
        String mayor,
        @Nullable String bio,
        int level,
        int memberCount,
        int totalChunks,
        double money,
        @Nullable Integer customColorRgb,
        Map<WorldRef, Set<Cell>> chunksByWorld,
        Map<WorldRef, ReferencePoint> spawnByWorld
) {
    public HuskTownSnapshot {
        name = name.strip();
        mayor = mayor == null || mayor.isBlank() ? "Unknown" : mayor.strip();
        bio = bio == null || bio.isBlank() ? null : bio.strip();
        level = Math.max(0, level);
        memberCount = Math.max(0, memberCount);
        totalChunks = Math.max(0, totalChunks);
        money = Double.isFinite(money) ? money : 0.0;
        chunksByWorld = Map.copyOf(chunksByWorld);
        spawnByWorld = Map.copyOf(spawnByWorld);
    }
}
