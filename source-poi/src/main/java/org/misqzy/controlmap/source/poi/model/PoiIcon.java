package org.misqzy.controlmap.source.poi.model;

import java.util.Objects;

public record PoiIcon(
        String id,
        String path,
        int anchorX,
        int anchorY,
        int width,
        int height
) {
    public PoiIcon {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(path, "path");
        if (id.isBlank()) {
            throw new IllegalArgumentException("Icon id cannot be blank");
        }
        if (path.isBlank()) {
            throw new IllegalArgumentException("Icon path cannot be blank");
        }
    }
}
