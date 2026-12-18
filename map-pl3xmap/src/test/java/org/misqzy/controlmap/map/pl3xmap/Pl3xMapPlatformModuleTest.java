package org.misqzy.controlmap.map.pl3xmap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.util.ArrayList;
import java.util.List;

import net.pl3x.map.core.markers.marker.Marker;
import net.pl3x.map.core.markers.marker.Polygon;
import org.junit.jupiter.api.Test;
import org.misqzy.controlmap.core.geometry.Footprint;
import org.misqzy.controlmap.core.geometry.Footprint.Point;
import org.misqzy.controlmap.core.model.AreaMarkerData;
import org.misqzy.controlmap.core.model.ColorRgba;
import org.misqzy.controlmap.core.model.HeightMode;

class Pl3xMapPlatformModuleTest {
    @Test
    void buildsCollisionFreeSanitizedLayerAndIconKeys() {
        var module = new Pl3xMapPlatformModule();
        assertEquals("pl3xmap", module.id());
        assertEquals("Pl3xMap", module.displayName());
        assertEquals("controlmap_towny.towns", Pl3xMapPlatformModule.layerKey("towny.towns"));
        assertEquals("controlmap_icon_town-level-city", Pl3xMapPlatformModule.iconKey("town-level-city"));
        assertNotEquals(Pl3xMapPlatformModule.sanitize("город1"), Pl3xMapPlatformModule.sanitize("город2"));
    }

    @Test
    void buildsPolygonsWithHolesAndEscapedTooltips() {
        var donut = new Footprint(
                List.of(new Point(0, 0), new Point(0, 30), new Point(30, 30), new Point(30, 0)),
                List.of(
                        List.of(new Point(10, 10), new Point(10, 20), new Point(20, 20), new Point(20, 10)),
                        List.of(new Point(1, 1), new Point(2, 2))
                ));
        var area = AreaMarkerData.builder()
                .id("town-1").label("<b>Town & Co</b>").detailHtml("<strong>Town</strong>").multiLocaleHtml("<strong>Town</strong>")
                .footprints(List.of(donut, new Footprint(List.of(new Point(0, 0)), List.of())))
                .lineColor(new ColorRgba(0x112233, 1.0f)).lineWidth(3)
                .fillColor(new ColorRgba(0x112233, 0.5f))
                .heightMode(HeightMode.FIXED).yLevel(64).heightOffset(0).depthTest(false).listed(false)
                .build();

        List<Marker<?>> markers = new ArrayList<>();
        Pl3xMapBackend.addAreaMarkers(markers, area);
        assertEquals(1, markers.size());
        var polygon = assertInstanceOf(Polygon.class, markers.getFirst());
        assertEquals(2, polygon.getPolylines().size());
        assertEquals("&lt;b&gt;Town &amp; Co&lt;/b&gt;", polygon.getOptions().getTooltip().getContent());
    }
}
