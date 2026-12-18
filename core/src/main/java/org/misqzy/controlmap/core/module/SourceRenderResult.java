package org.misqzy.controlmap.core.module;

import java.util.LinkedHashMap;
import java.util.Map;

import org.misqzy.controlmap.core.model.RenderedLayer;
import org.misqzy.controlmap.core.model.WorldRef;

public record SourceRenderResult(Map<WorldRef, Map<String, RenderedLayer>> worlds,
                                 int totalEntities, long totalClaims) {
    public SourceRenderResult {
        if (worlds == null || worlds.isEmpty()) {
            worlds = Map.of();
        } else {
            var copy = new LinkedHashMap<WorldRef, Map<String, RenderedLayer>>(worlds.size());
            worlds.forEach((world, layers) -> copy.put(world, layers == null ? Map.of() : Map.copyOf(layers)));
            worlds = Map.copyOf(copy);
        }
    }
}
