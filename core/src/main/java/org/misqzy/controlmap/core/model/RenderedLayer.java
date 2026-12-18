package org.misqzy.controlmap.core.model;

import java.util.Map;

public record RenderedLayer(LayerDescriptor descriptor,
                            Map<String, AreaMarkerData> areas,
                            Map<String, PointMarkerData> points) {
    public RenderedLayer {
        areas = areas == null ? Map.of() : Map.copyOf(areas);
        points = points == null ? Map.of() : Map.copyOf(points);
    }
}
