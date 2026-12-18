package org.misqzy.controlmap.core.geometry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.misqzy.controlmap.core.geometry.Footprint.Point;

class PlotGeometryTest {
    @Test
    void preservesHolesAndOutpostsAtNegativeCoordinates() {
        Set<Cell> cells = new HashSet<>();
        for (int x = -2; x <= 0; x++) {
            for (int z = -2; z <= 0; z++) {
                if (x != -1 || z != -1) {
                    cells.add(new Cell(x, z));
                }
            }
        }
        cells.add(new Cell(1, 1));

        List<Footprint> footprints = PlotGeometry.merge(cells, 10);
        assertEquals(2, footprints.size());
        var ring = footprints.stream().filter(shape -> !shape.holes().isEmpty()).findFirst().orElseThrow();
        assertEquals(Set.of(new Point(-20, -20), new Point(-20, 10), new Point(10, -20), new Point(10, 10)),
                Set.copyOf(ring.outline()));
        assertEquals(Set.of(new Point(-10, -10), new Point(-10, 0), new Point(0, -10), new Point(0, 0)),
                Set.copyOf(ring.holes().getFirst()));
    }

    @Test
    void fastPathHandlesSingleCellAndSingleRowStrip() {
        List<Footprint> single = PlotGeometry.merge(Set.of(new Cell(-1, 2)), 16);
        assertEquals(1, single.size());
        assertTrue(single.getFirst().holes().isEmpty());
        assertEquals(Set.of(new Point(-16, 32), new Point(-16, 48), new Point(0, 32), new Point(0, 48)),
                Set.copyOf(single.getFirst().outline()));

        List<Footprint> strip = PlotGeometry.merge(Set.of(new Cell(0, 0), new Cell(1, 0), new Cell(2, 0)), 16);
        assertEquals(1, strip.size());
        assertTrue(strip.getFirst().holes().isEmpty());
        assertEquals(Set.of(new Point(0, 0), new Point(0, 16), new Point(48, 0), new Point(48, 16)),
                Set.copyOf(strip.getFirst().outline()));
    }

    @Test
    void rejectsNonPositiveCellSize() {
        assertThrows(IllegalArgumentException.class, () -> PlotGeometry.merge(Set.of(new Cell(0, 0)), 0));
    }

    @Test
    void splitsFootprintsWithHolesIntoHoleFreeRings() {
        Set<Cell> donutCells = new HashSet<>();
        for (int x = 0; x < 3; x++) {
            for (int z = 0; z < 3; z++) {
                if (x != 1 || z != 1) {
                    donutCells.add(new Cell(x, z));
                }
            }
        }
        Footprint donut = PlotGeometry.merge(donutCells, 10).getFirst();
        assertEquals(1, donut.holes().size());

        List<List<Point>> parts = PlotGeometry.splitHoles(donut);
        assertTrue(parts.size() >= 2);
        double totalArea = parts.stream().mapToDouble(PlotGeometryTest::polygonArea).sum();
        assertEquals(800.0, totalArea, 0.01);

        Footprint plain = PlotGeometry.merge(Set.of(new Cell(0, 0)), 10).getFirst();
        assertEquals(List.of(plain.outline()), PlotGeometry.splitHoles(plain));
        assertTrue(PlotGeometry.splitHoles(new Footprint(List.of(new Point(0, 0), new Point(1, 1)), List.of())).isEmpty());
    }

    @Test
    void splitHolesHandlesManyHolesAndPreClosedRingsWithoutFillingHoles() {
        // 40 holes arranged in a 5x8 grid inside a large claimed rectangle (15x21 cells = 315 - 40 = 275 cells).
        Set<Cell> cells = new HashSet<>();
        for (int x = 0; x < 17; x++) {
            for (int z = 0; z < 11; z++) {
                boolean isHole = (x % 2 == 1) && (z % 2 == 1);
                if (!isHole) {
                    cells.add(new Cell(x, z));
                }
            }
        }
        Footprint swissCheese = PlotGeometry.merge(cells, 10).getFirst();
        assertEquals(40, swissCheese.holes().size());
        double expectedArea = cells.size() * 100.0;

        List<List<Point>> parts = PlotGeometry.splitHoles(swissCheese);
        double totalArea = parts.stream().mapToDouble(PlotGeometryTest::polygonArea).sum();
        assertEquals(expectedArea, totalArea, 0.01);

        // Pre-closed outline & hole rings should not fail or duplicate closing coordinates.
        List<Point> closedOutline = List.of(
                new Point(0, 0), new Point(0, 30), new Point(30, 30), new Point(30, 0), new Point(0, 0));
        List<Point> closedHole = List.of(
                new Point(10, 10), new Point(20, 10), new Point(20, 20), new Point(10, 20), new Point(10, 10));
        List<List<Point>> closedParts = PlotGeometry.splitHoles(new Footprint(closedOutline, List.of(closedHole)));
        assertEquals(800.0, closedParts.stream().mapToDouble(PlotGeometryTest::polygonArea).sum(), 0.01);
    }

    private static double polygonArea(List<Point> ring) {
        double area = 0.0;
        for (int i = 0; i < ring.size(); i++) {
            Point a = ring.get(i);
            Point b = ring.get((i + 1) % ring.size());
            area += a.x() * b.z() - b.x() * a.z();
        }
        return Math.abs(area) * 0.5;
    }
}
