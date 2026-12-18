package org.misqzy.controlmap.source.shops;

import org.misqzy.controlmap.core.model.WorldRef;

public record ShopSnapshot(
        String id,
        String provider,
        WorldRef world,
        double x,
        double y,
        double z,
        String owner,
        String itemName,
        double price,
        Mode mode,
        int stock,
        boolean unlimited
) {
    public enum Mode {
        SELLING,
        BUYING
    }

    public ShopSnapshot {
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
            throw new IllegalArgumentException("Shop coordinates must be finite");
        }
        if (!Double.isFinite(price) || price < 0.0) {
            throw new IllegalArgumentException("Shop price must be finite and non-negative");
        }
    }
}
