package org.misqzy.controlmap.map.squaremap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.misqzy.controlmap.core.geometry.Footprint;
import org.misqzy.controlmap.core.geometry.Footprint.Point;
import org.misqzy.controlmap.core.model.AreaMarkerData;
import org.misqzy.controlmap.core.model.ColorRgba;
import org.misqzy.controlmap.core.model.HeightMode;
import org.misqzy.controlmap.core.model.LayerDescriptor;
import org.misqzy.controlmap.core.model.RenderedLayer;
import xyz.jpenilla.squaremap.api.SimpleLayerProvider;
import xyz.jpenilla.squaremap.api.marker.Polygon;

class SquaremapPlatformModuleTest {
    @Test
    void sanitizesKeysWithoutCollisionsForNonAsciiAndPunctuation() {
        var module = new SquaremapPlatformModule();
        assertEquals("squaremap", module.id());
        assertEquals("squaremap", module.displayName());
        assertEquals("controlmap_layer_towny.towns", SquaremapBackend.layerKey("towny.towns").getKey());
        assertEquals("town-level-city", SquaremapPlatformModule.sanitize("town-level-City"));
        assertNotEquals(SquaremapPlatformModule.sanitize("город1"), SquaremapPlatformModule.sanitize("город2"));
        assertNotEquals(SquaremapPlatformModule.sanitize("a:b"), SquaremapPlatformModule.sanitize("a/b"));
    }

    @Test
    void syncsPolygonsWithHolesEscapesTooltipsAndRemovesStaleMarkers() {
        var backend = new SquaremapBackend();
        var provider = SimpleLayerProvider.builder("Towns").build();
        var descriptor = new LayerDescriptor("towny.towns", "towny", "basic", "Towns", false, 10, 10, Map.of());
        var donut = new Footprint(
                List.of(new Point(0, 0), new Point(0, 30), new Point(30, 30), new Point(30, 0)),
                List.of(List.of(new Point(10, 10), new Point(10, 20), new Point(20, 20), new Point(20, 10))));
        var area = AreaMarkerData.builder()
                .id("town-1").label("<script>Alpha</script>").detailHtml("<b>Alpha</b>").multiLocaleHtml("<b>Alpha</b>")
                .footprints(List.of(donut))
                .lineColor(new ColorRgba(0x112233, 1.0f)).lineWidth(2)
                .fillColor(new ColorRgba(0x112233, 0.25f))
                .heightMode(HeightMode.FIXED).yLevel(64).heightOffset(0).depthTest(false).listed(false)
                .build();
        var layer = new RenderedLayer(descriptor, Map.of("town-1", area), Map.of());

        backend.syncLayer(provider, layer);
        assertEquals(1, provider.registeredMarkers().size());
        var marker = (Polygon) provider.registeredMarkers().values().iterator().next();
        assertEquals(1, marker.negativeSpace().size());
        assertEquals("&lt;script&gt;Alpha&lt;/script&gt;", marker.markerOptions().hoverTooltip());
        assertFalse(marker.markerOptions().hoverTooltip().contains("<script>"));

        // Clearing via null layer removes stale markers cleanly.
        backend.syncLayer(provider, null);
        assertTrue(provider.registeredMarkers().isEmpty());
    }

    @Test
    void passesAnchorAndTooltipAnchorInCorrectOrderAndDistinguishesAreaAndPointKeys() {
        var iconSpec = new org.misqzy.controlmap.core.model.IconSpec(
                "statue", "control-map/poi/statue.png", 16, 32, 32, 32);
        var point = new org.misqzy.controlmap.core.model.PointMarkerData(
                "statue-1", 10.5, 64.0, -20.5, iconSpec, "<b>Hero</b>", "<b>Hero</b>", "<b>Hero</b>");
        var iconMarker = SquaremapBackend.buildIconMarker(point, SquaremapBackend.iconKey("statue"), 16, 16);

        assertEquals(xyz.jpenilla.squaremap.api.Point.of(16.0, 32.0), iconMarker.anchor());
        assertEquals(xyz.jpenilla.squaremap.api.Point.of(0.0, -16.0), iconMarker.tooltipAnchor());
        assertEquals(32, iconMarker.sizeX());
        assertEquals(32, iconMarker.sizeZ());
        assertEquals("&lt;b&gt;Hero&lt;/b&gt;", iconMarker.markerOptions().hoverTooltip());
        assertNotEquals(SquaremapBackend.areaMarkerKey("x"), SquaremapBackend.pointMarkerKey("x"));
    }
}
