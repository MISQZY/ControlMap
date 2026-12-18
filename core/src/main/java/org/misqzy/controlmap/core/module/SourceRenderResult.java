package org.misqzy.controlmap.core.module;

import java.util.Map;

import org.misqzy.controlmap.core.model.RenderedLayer;
import org.misqzy.controlmap.core.model.WorldRef;

public record SourceRenderResult(Map<WorldRef, Map<String, RenderedLayer>> worlds,
                                 int totalEntities, long totalClaims) {
    public SourceRenderResult {
        worlds = worlds == null ? Map.of() : Map.copyOf(worlds);
    }
}
