package org.misqzy.controlmap.map.bluemap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import de.bluecolored.bluemap.api.markers.ExtrudeMarker;
import de.bluecolored.bluemap.api.markers.POIMarker;
import de.bluecolored.bluemap.api.markers.ShapeMarker;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.misqzy.controlmap.core.geometry.Footprint;
import org.misqzy.controlmap.core.geometry.Footprint.Point;
import org.misqzy.controlmap.core.model.AreaMarkerData;
import org.misqzy.controlmap.core.model.ColorRgba;
import org.misqzy.controlmap.core.model.FrameMetadata;
import org.misqzy.controlmap.core.model.HeightMode;
import org.misqzy.controlmap.core.model.IconSpec;
import org.misqzy.controlmap.core.model.LayerDescriptor;
import org.misqzy.controlmap.core.model.PointMarkerData;
import org.misqzy.controlmap.core.model.ReferencePoint;
import org.misqzy.controlmap.core.model.RenderFrame;
import org.misqzy.controlmap.core.model.RenderedLayer;
import org.misqzy.controlmap.core.model.WorldRef;

class BlueMapPlatformTest {
    @TempDir
    Path tempDir;

    @Test
    void adapts2dShapesExtrusionsAndCustomTownLevelPoiMarkersWithCaching() {
        var world = new WorldRef(UUID.randomUUID(), "world");
        var descriptor = new LayerDescriptor("towny.towns", "towny", "basic", "Towns", false, 10, 10,
                Map.of("en", "Towns", "ru", "Города"));
        var footprint = new Footprint(
                List.of(new Point(0, 0), new Point(0, 16), new Point(16, 16), new Point(16, 0)),
                List.of());
        var shapeArea = AreaMarkerData.builder()
                .id("town-1").label("Alpha").detailHtml("<b>Alpha</b>").multiLocaleHtml("<b>Alpha</b>")
                .footprints(List.of(footprint))
                .lineColor(new ColorRgba(0x112233, 1.0f)).lineWidth(3)
                .fillColor(new ColorRgba(0x112233, 0.25f))
                .heightMode(HeightMode.SPAWN).yLevel(64).heightOffset(0.5f).depthTest(false).listed(false)
                .referencePoints(List.of(new ReferencePoint(8, 70, 8)))
                .build();
        var extrudeArea = AreaMarkerData.builder()
                .id("town-2").label("Beta").detailHtml("<b>Beta</b>").multiLocaleHtml("<b>Beta</b>")
                .footprints(List.of(footprint))
                .lineColor(new ColorRgba(0xFFFFFF, 1.0f)).lineWidth(2)
                .fillColor(new ColorRgba(0xFFFFFF, 0.2f))
                .heightMode(HeightMode.EXTRUDE).yLevel(60).heightOffset(12).depthTest(true).listed(true)
                .build();
        var cityIcon = new IconSpec("town-level-city", "control-map/city.png", 16, 32, 24, 24);
        var point = new PointMarkerData("town-1.town-level-city.0", 8, 70, 8, cityIcon,
                "City · Alpha", "City · Alpha", "City · Alpha");

        var metadata = new FrameMetadata(List.of(descriptor), Map.of(cityIcon.key(), cityIcon),
                Map.of("basic", Map.of("en", "Basic")), Map.of("hide", Map.of("en", "Hide")), true);
        var layer = new RenderedLayer(descriptor, Map.of("town-1", shapeArea, "town-2", extrudeArea),
                Map.of(point.id(), point));
        var frame = new RenderFrame(metadata, Map.of(world, Map.of(descriptor.id(), layer)));

        var adapter = new BlueMapFrameAdapter();
        var result = adapter.adapt(frame);
        var markers = result.get(world.id()).get(descriptor.id()).getMarkers();

        var shape = assertInstanceOf(ShapeMarker.class, markers.get("town-1.0"));
        assertEquals(70.5f, shape.getShapeY());
        assertEquals(3, shape.getLineWidth());

        var extrude = assertInstanceOf(ExtrudeMarker.class, markers.get("town-2.0"));
        assertEquals(60.0f, extrude.getShapeMinY());
        assertEquals(72.0f, extrude.getShapeMaxY());
        assertTrue(extrude.isDepthTestEnabled());

        var poi = assertInstanceOf(POIMarker.class, markers.get("town-1.town-level-city.0"));
        assertEquals("control-map/city.png", poi.getIconAddress());
        assertEquals(32, poi.getAnchor().getY());

        assertSame(result, adapter.adapt(frame));
    }

    @Test
    void writesWebControlsSettingsIncludingPointSizes() throws Exception {
        var descriptor = new LayerDescriptor("towny.towns", "towny", "basic", "Towns", false, 10, 10,
                Map.of("en", "Towns", "ru", "Города"));
        var cityIcon = new IconSpec("town-level-city", "control-map/city.png", 16, 32, 28, 30);
        var metadata = new FrameMetadata(List.of(descriptor), Map.of(cityIcon.key(), cityIcon),
                Map.of("basic", Map.of("en", "Basic", "ru", "Основные")),
                Map.of("towny", Map.of("en", "Towny", "ru", "Города (Towny)")),
                Map.of("layers", Map.of("en", "ControlMap layers", "ru", "Слои ControlMap"),
                        "hide", Map.of("en", "Hide"),
                        "search", Map.of("en", "Search", "ru", "Поиск")), true);

        BlueMapWebControls.writeSettings(tempDir, metadata);
        String body = Files.readString(tempDir.resolve("controls-settings.txt"));
        assertTrue(body.contains("&toolbar=true"));
        assertTrue(body.contains("&toolbar.layers.en=ControlMap+layers"));
        assertTrue(body.contains("&toolbar.search.en=Search"));
        assertTrue(body.contains("&layer.control-map.towny.towns=Towns"));
        assertTrue(body.contains("&group-of.control-map.towny.towns=basic"));
        assertTrue(body.contains("&module-of.control-map.towny.towns=towny"));
        assertTrue(body.contains("&module.towny.en=Towny"));
        assertTrue(body.contains("&point-width.town-level-city=28"));
        assertTrue(body.contains("&point-height.town-level-city=30"));
        assertTrue(body.contains("&point-path-width.control-map%2Fcity.png=28"));
        assertTrue(body.contains("&point-path-height.control-map%2Fcity.png=30"));

        Files.writeString(tempDir.resolve("layer-controls.js"), "console.log('a');");
        Files.writeString(tempDir.resolve("control-map.css"), ".x{}");
        String stamp1 = BlueMapWebControls.assetStamp(tempDir);
        Files.writeString(tempDir.resolve("layer-controls.js"), "console.log('a');");
        assertEquals(stamp1, BlueMapWebControls.assetStamp(tempDir));
    }

    @Test
    void handlesHolesSkipsDegenerateRingsAndSupportsDistancesAndEmptyLayerSets() {
        var world = new WorldRef(UUID.randomUUID(), "world");
        var descriptor = new LayerDescriptor("towny.towns", "towny", "basic", "Towns", false, 10, 10, Map.of());
        var donut = new Footprint(
                List.of(new Point(0, 0), new Point(0, 30), new Point(30, 30), new Point(30, 0)),
                List.of(
                        List.of(new Point(10, 10), new Point(10, 20), new Point(20, 20), new Point(20, 10)),
                        List.of(new Point(1, 1), new Point(2, 2)) // degenerate hole skipped
                ));
        var degenerateOutline = new Footprint(List.of(new Point(0, 0), new Point(1, 1)), List.of());
        var area = AreaMarkerData.builder()
                .id("donut").label("Donut").detailHtml("<b>Donut</b>").multiLocaleHtml("<b>Donut</b>")
                .footprints(List.of(degenerateOutline, donut))
                .lineColor(new ColorRgba(0x112233, 1.0f)).lineWidth(2)
                .fillColor(new ColorRgba(0x112233, 0.25f))
                .heightMode(HeightMode.FIXED).yLevel(70).heightOffset(0).depthTest(false).listed(true)
                .build();
        var icon = new IconSpec("statue", "control-map/poi/statue.png", 16, 32, 32, 32);
        var point = new PointMarkerData("poi.statue.0", 5, 70, 5, icon, "Statue", "Statue", "Statue", 10.0, 250.0);

        var metadata = new FrameMetadata(List.of(descriptor), Map.of(icon.key(), icon), Map.of(), Map.of(), false);
        var layer = new RenderedLayer(descriptor, Map.of("donut", area), Map.of(point.id(), point));
        var adapter = new BlueMapFrameAdapter();
        var sets = adapter.emptyLayerSets(metadata);
        assertTrue(sets.containsKey("towny.towns"));

        var result = adapter.adapt(new RenderFrame(metadata, Map.of(world, Map.of(descriptor.id(), layer))));
        var markers = result.get(world.id()).get(descriptor.id()).getMarkers();
        assertEquals(2, markers.size());
        var shape = assertInstanceOf(ShapeMarker.class, markers.get("donut.0"));
        assertEquals(1, shape.getHoles().size());
        assertEquals(70.0f, shape.getShapeY());
        var poi = assertInstanceOf(POIMarker.class, markers.get("poi.statue.0"));
        assertEquals(10.0, poi.getMinDistance());
        assertEquals(250.0, poi.getMaxDistance());
    }

    @Test
    void normalizesLocaleKeysAndSafelySkipsInvalidOrRemoteIcons() throws Exception {
        var descriptor = new LayerDescriptor("towny.towns", "towny", "basic", "Towns", false, 10, 10,
                Map.of("en-US", "Towns", "RU", "Города"));
        var metadata = new FrameMetadata(
                List.of(descriptor),
                Map.of(
                        "remote", new IconSpec("remote", "https://example.com/icon.png", 8, 8, 16, 16),
                        "escape", new IconSpec("escape", "../evil.png", 8, 8, 16, 16),
                        "root", new IconSpec("root", ".", 8, 8, 16, 16),
                        "bad", new IconSpec("bad", "bad\0path.png", 8, 8, 16, 16),
                        "ok", new IconSpec("ok", "control-map/ok.png", 8, 8, 16, 16)
                ),
                Map.of("basic", Map.of("PT-BR", "Básico")),
                Map.of("towny", Map.of("ZH-CN", "城镇")),
                Map.of("layers", Map.of("DE-DE", "Ebenen")),
                true
        );

        BlueMapWebControls.writeSettings(tempDir, metadata);
        String body = Files.readString(tempDir.resolve("controls-settings.txt"));
        assertTrue(body.contains("&label.control-map.towny.towns.en_us=Towns"));
        assertTrue(body.contains("&label.control-map.towny.towns.ru="));
        assertTrue(body.contains("&group.basic.pt_br="));
        assertTrue(body.contains("&module.towny.zh_cn="));
        assertTrue(body.contains("&toolbar.layers.de_de=Ebenen"));

        var stubEnv = (org.misqzy.controlmap.core.module.ModuleEnvironment) java.lang.reflect.Proxy.newProxyInstance(
                org.misqzy.controlmap.core.module.ModuleEnvironment.class.getClassLoader(),
                new Class<?>[]{org.misqzy.controlmap.core.module.ModuleEnvironment.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "loadIconBytes" -> "control-map/ok.png".equals(args[0])
                            ? java.util.Optional.of(new byte[]{1, 2, 3})
                            : java.util.Optional.empty();
                    case "logger" -> java.util.logging.Logger.getAnonymousLogger();
                    case "dataDirectory" -> tempDir;
                    case "pluginVersion" -> "1.0.0";
                    default -> null;
                });
        Path webRoot = tempDir.resolve("webroot");
        Files.createDirectories(webRoot);
        var controls = new BlueMapWebControls(stubEnv, () -> {});
        controls.installIcons(webRoot, metadata);
        assertTrue(Files.isRegularFile(webRoot.resolve("control-map/ok.png")));

        // Custom user icons outside control-map/ must never be overwritten if already present.
        Path customIcon = webRoot.resolve("assets/custom/town.png");
        Files.createDirectories(customIcon.getParent());
        byte[] originalUserBytes = new byte[]{9, 8, 7, 6};
        Files.write(customIcon, originalUserBytes);
        var customMeta = new FrameMetadata(
                List.of(descriptor),
                Map.of("town", new IconSpec("town", "assets/custom/town.png", 17, 17, 34, 34)),
                Map.of(), Map.of(), Map.of(), true
        );
        controls.installIcons(webRoot, customMeta);
        org.junit.jupiter.api.Assertions.assertArrayEquals(originalUserBytes, Files.readAllBytes(customIcon));
    }
}
