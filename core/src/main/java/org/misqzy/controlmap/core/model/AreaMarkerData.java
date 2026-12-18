package org.misqzy.controlmap.core.model;

import java.util.List;

import lombok.Builder;
import org.misqzy.controlmap.core.geometry.Footprint;

@Builder(toBuilder = true)
public record AreaMarkerData(String id, String label, String detailHtml, String multiLocaleHtml,
                             List<Footprint> footprints, ColorRgba lineColor, int lineWidth,
                             ColorRgba fillColor, HeightMode heightMode, float yLevel,
                             float heightOffset, boolean depthTest, boolean listed,
                             List<ReferencePoint> referencePoints) {
    public AreaMarkerData {
        footprints = footprints == null ? List.of() : List.copyOf(footprints);
        referencePoints = referencePoints == null ? List.of() : List.copyOf(referencePoints);
    }
}
