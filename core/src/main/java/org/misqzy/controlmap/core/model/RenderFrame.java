package org.misqzy.controlmap.core.model;

import java.util.LinkedHashMap;
import java.util.Map;

public record RenderFrame(FrameMetadata metadata, Map<WorldRef, Map<String, RenderedLayer>> worlds) {
    public RenderFrame {
        if (worlds == null || worlds.isEmpty()) {
            worlds = Map.of();
        } else {
            var copy = new LinkedHashMap<WorldRef, Map<String, RenderedLayer>>(worlds.size());
            worlds.forEach((world, layers) -> copy.put(world, layers == null ? Map.of() : Map.copyOf(layers)));
            worlds = Map.copyOf(copy);
        }
    }
}
