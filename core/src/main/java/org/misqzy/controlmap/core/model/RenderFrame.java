package org.misqzy.controlmap.core.model;

import java.util.Map;

public record RenderFrame(FrameMetadata metadata, Map<WorldRef, Map<String, RenderedLayer>> worlds) {
    public RenderFrame {
        worlds = worlds == null ? Map.of() : Map.copyOf(worlds);
    }
}
