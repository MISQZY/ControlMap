package org.misqzy.controlmap.core.geometry;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.stream.IntStream;

import lombok.experimental.UtilityClass;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.LinearRing;
import org.locationtech.jts.geom.Polygon;
import org.locationtech.jts.geom.TopologyException;
import org.locationtech.jts.operation.union.UnaryUnionOp;
import org.misqzy.controlmap.core.geometry.Footprint.Point;

@UtilityClass
public final class PlotGeometry {
    private static final GeometryFactory FACTORY = new GeometryFactory();
    private static final Comparator<Cell> ROW_ORDER = Comparator.comparingInt(Cell::z).thenComparingInt(Cell::x);

    public static List<Footprint> merge(Set<Cell> cells, int cellSize) {
        if (cellSize <= 0) {
            throw new IllegalArgumentException("Cell size must be positive");
        }
        if (cells.isEmpty()) {
            return List.of();
        }
        if (cells.size() == 1) {
            Cell only = cells.iterator().next();
            return List.of(rectangle(only.x(), only.x(), only.z(), only.z(), cellSize));
        }

        Cell[] sorted = cells.toArray(Cell[]::new);
        Arrays.sort(sorted, ROW_ORDER);

        var strips = new ArrayList<Strip>();
        Map<Long, Strip> lastBySpan = new HashMap<>();
        Cell start = sorted[0];
        Cell end = start;
        for (int index = 1; index < sorted.length; index++) {
            Cell cell = sorted[index];
            if (cell.z() != end.z() || cell.x() != (long) end.x() + 1) {
                addStrip(strips, lastBySpan, start.x(), end.x(), end.z());
                start = cell;
            }
            end = cell;
        }
        addStrip(strips, lastBySpan, start.x(), end.x(), end.z());

        if (strips.size() == 1) {
            Strip only = strips.getFirst();
            return List.of(rectangle(only.x1, only.x2, only.z1, only.z2, cellSize));
        }

        var geometries = new ArrayList<Geometry>(strips.size());
        for (Strip strip : strips) {
            geometries.add(strip.toGeometry(cellSize));
        }
        Geometry union = UnaryUnionOp.union(geometries);
        union.normalize();
        List<Polygon> polygons = new ArrayList<>();
        collectPolygons(union, polygons);
        return polygons.stream()
                .map(PlotGeometry::footprint)
                .toList();
    }

    private static void addStrip(List<Strip> strips, Map<Long, Strip> lastBySpan, int x1, int x2, int z) {
        long spanKey = ((long) x1 << 32) | (x2 & 0xffffffffL);
        Strip previous = lastBySpan.get(spanKey);
        if (previous != null && previous.z2 == (long) z - 1) {
            previous.z2 = z;
            return;
        }
        Strip strip = new Strip(x1, x2, z, z);
        strips.add(strip);
        lastBySpan.put(spanKey, strip);
    }

    private static Footprint rectangle(int x1Cell, int x2Cell, int z1Cell, int z2Cell, int size) {
        double x1 = (double) x1Cell * size;
        double x2 = ((double) x2Cell + 1) * size;
        double z1 = (double) z1Cell * size;
        double z2 = ((double) z2Cell + 1) * size;
        return new Footprint(List.of(
                new Point(x1, z1),
                new Point(x1, z2),
                new Point(x2, z2),
                new Point(x2, z1)
        ), List.of());
    }

    private static final class Strip {
        private final int x1;
        private final int x2;
        private final int z1;
        private int z2;

        private Strip(int x1, int x2, int z1, int z2) {
            this.x1 = x1;
            this.x2 = x2;
            this.z1 = z1;
            this.z2 = z2;
        }

        private Geometry toGeometry(int size) {
            return FACTORY.toGeometry(new Envelope(
                    (double) x1 * size, ((double) x2 + 1) * size,
                    (double) z1 * size, ((double) z2 + 1) * size));
        }
    }

    /**
     * Converts a {@link Footprint} (possibly containing interior holes) into one or more
     * hole-free exterior rings for map platforms whose area markers do not natively support holes.
     */
    public static List<List<Point>> splitHoles(Footprint footprint) {
        if (footprint.outline().size() < 3) {
            return List.of();
        }
        List<List<Point>> validHoles = footprint.holes().stream()
                .filter(hole -> hole.size() >= 3)
                .toList();
        if (validHoles.isEmpty()) {
            return List.of(footprint.outline());
        }
        try {
            Polygon initial = toPolygon(footprint.outline(), validHoles);
            if (initial == null || initial.isEmpty()) {
                return List.of(footprint.outline());
            }
            List<List<Point>> result = new ArrayList<>();
            Queue<Polygon> queue = new ArrayDeque<>();
            queue.add(initial);
            int maxSplits = Math.max(64, validHoles.size() * 8);
            int splitsRemaining = maxSplits;
            while (!queue.isEmpty()) {
                Polygon poly = queue.poll();
                int holesBefore = poly.getNumInteriorRing();
                if (holesBefore == 0) {
                    List<Point> ring = points(poly.getExteriorRing());
                    if (ring.size() >= 3) {
                        result.add(ring);
                    }
                    continue;
                }
                if (splitsRemaining <= 0) {
                    List<Point> fallback = points(poly.getExteriorRing());
                    if (fallback.size() >= 3) {
                        result.add(fallback);
                    }
                    continue;
                }
                splitsRemaining--;
                Envelope env = poly.getEnvelopeInternal();
                Envelope holeEnv = poly.getInteriorRingN(0).getEnvelopeInternal();
                double cutX = (holeEnv.getMinX() + holeEnv.getMaxX()) * 0.5;
                List<Polygon> vertical = new ArrayList<>(4);
                collectPolygons(poly.intersection(FACTORY.toGeometry(
                        new Envelope(env.getMinX() - 1.0, cutX, env.getMinY() - 1.0, env.getMaxY() + 1.0))), vertical);
                collectPolygons(poly.intersection(FACTORY.toGeometry(
                        new Envelope(cutX, env.getMaxX() + 1.0, env.getMinY() - 1.0, env.getMaxY() + 1.0))), vertical);
                if (madeSplitProgress(vertical, holesBefore)) {
                    queue.addAll(vertical);
                    continue;
                }
                double cutY = (holeEnv.getMinY() + holeEnv.getMaxY()) * 0.5;
                List<Polygon> horizontal = new ArrayList<>(4);
                collectPolygons(poly.intersection(FACTORY.toGeometry(
                        new Envelope(env.getMinX() - 1.0, env.getMaxX() + 1.0, env.getMinY() - 1.0, cutY))), horizontal);
                collectPolygons(poly.intersection(FACTORY.toGeometry(
                        new Envelope(env.getMinX() - 1.0, env.getMaxX() + 1.0, cutY, env.getMaxY() + 1.0))), horizontal);
                if (madeSplitProgress(horizontal, holesBefore)) {
                    queue.addAll(horizontal);
                } else {
                    List<Point> fallback = points(poly.getExteriorRing());
                    if (fallback.size() >= 3) {
                        result.add(fallback);
                    }
                }
            }
            return result.isEmpty() ? List.of(footprint.outline()) : List.copyOf(result);
        } catch (TopologyException | IllegalArgumentException exception) {
            return List.of(footprint.outline());
        }
    }

    private static boolean madeSplitProgress(List<Polygon> pieces, int holesBefore) {
        if (pieces.isEmpty()) {
            return false;
        }
        if (pieces.size() > 1) {
            return true;
        }
        return pieces.getFirst().getNumInteriorRing() < holesBefore;
    }

    private static void collectPolygons(Geometry geometry, List<Polygon> out) {
        if (geometry.isEmpty()) {
            return;
        }
        if (geometry instanceof Polygon polygon) {
            out.add(polygon);
            return;
        }
        for (int i = 0; i < geometry.getNumGeometries(); i++) {
            Geometry part = geometry.getGeometryN(i);
            if (part != geometry) {
                collectPolygons(part, out);
            }
        }
    }

    private static Polygon toPolygon(List<Point> outline, List<List<Point>> holes) {
        LinearRing shell = toRing(outline);
        LinearRing[] holeRings = holes.stream().map(PlotGeometry::toRing).toArray(LinearRing[]::new);
        return FACTORY.createPolygon(shell, holeRings);
    }

    private static LinearRing toRing(List<Point> ring) {
        int count = ring.size();
        if (count > 1 && ring.getFirst().equals(ring.getLast())) {
            count--;
        }
        Coordinate[] coords = new Coordinate[count + 1];
        for (int i = 0; i < count; i++) {
            coords[i] = new Coordinate(ring.get(i).x(), ring.get(i).z());
        }
        coords[count] = coords[0];
        return FACTORY.createLinearRing(coords);
    }

    private static Footprint footprint(Polygon polygon) {
        return new Footprint(
                points(polygon.getExteriorRing()),
                IntStream.range(0, polygon.getNumInteriorRing())
                        .mapToObj(polygon::getInteriorRingN)
                        .map(PlotGeometry::points)
                        .toList()
        );
    }

    private static List<Point> points(LinearRing ring) {
        var coordinates = ring.getCoordinates();
        int size = coordinates.length - 1;
        List<Point> points = new ArrayList<>();
        for (int index = 0; index < size; index++) {
            var before = coordinates[(index + size - 1) % size];
            var current = coordinates[index];
            var after = coordinates[index + 1];
            boolean straight = (before.x == current.x && current.x == after.x)
                    || (before.y == current.y && current.y == after.y);
            if (!straight) {
                points.add(new Point(current.x, current.y));
            }
        }
        return points;
    }
}
