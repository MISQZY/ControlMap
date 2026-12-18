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
}
