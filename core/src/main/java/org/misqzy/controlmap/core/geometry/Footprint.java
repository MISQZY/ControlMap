package org.misqzy.controlmap.core.geometry;

import java.util.List;

public record Footprint(List<Point> outline, List<List<Point>> holes) {
    public Footprint {
        outline = List.copyOf(outline);
        holes = holes.stream().map(List::copyOf).toList();
    }

    public record Point(double x, double z) {}
}
