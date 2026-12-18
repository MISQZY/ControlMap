package org.misqzy.controlmap.core.model;

public record PointMarkerData(String id, double x, double y, double z, IconSpec icon,
                              String label, String detailHtml, String multiLocaleHtml,
                              double minDistance, double maxDistance, boolean listed) {
    public PointMarkerData(String id, double x, double y, double z, IconSpec icon,
                           String label, String detailHtml, String multiLocaleHtml,
                           double minDistance, double maxDistance) {
        this(id, x, y, z, icon, label, detailHtml, multiLocaleHtml, minDistance, maxDistance, true);
    }

    public PointMarkerData(String id, double x, double y, double z, IconSpec icon,
                           String label, String detailHtml, String multiLocaleHtml) {
        this(id, x, y, z, icon, label, detailHtml, multiLocaleHtml, 0.0, 0.0, true);
    }
}
