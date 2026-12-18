package org.misqzy.controlmap.core.model;

public record ReferencePoint(double x, double y, double z) {
    public double distanceSquared(double otherX, double otherZ) {
        double dx = x - otherX;
        double dz = z - otherZ;
        return dx * dx + dz * dz;
    }
}
