package org.misqzy.controlmap.source.griefprevention;

import org.misqzy.controlmap.core.model.WorldRef;

public record GriefPreventionClaimSnapshot(
        String id,
        WorldRef world,
        String owner,
        boolean adminClaim,
        boolean subclaim,
        double minX,
        double minZ,
        double maxX,
        double maxZ,
        double referenceY,
        int area,
        int subclaimCount
) {
    public GriefPreventionClaimSnapshot {
        if (!Double.isFinite(minX) || !Double.isFinite(minZ) || !Double.isFinite(maxX) || !Double.isFinite(maxZ)
                || !Double.isFinite(referenceY)) {
            throw new IllegalArgumentException("GriefPrevention claim coordinates must be finite");
        }
        owner = owner == null || owner.isBlank() ? (adminClaim ? "Administrator" : "Unknown") : owner.strip();
        area = Math.max(0, area);
        subclaimCount = Math.max(0, subclaimCount);
    }
}
