package org.misqzy.controlmap.core.model;

public record IconSpec(String key, String path, int anchorX, int anchorY, int width, int height) {
    public IconSpec(String key, String path, int anchorX, int anchorY) {
        this(key, path, anchorX, anchorY, 0, 0);
    }
}
