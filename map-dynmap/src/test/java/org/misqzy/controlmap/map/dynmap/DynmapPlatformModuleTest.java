package org.misqzy.controlmap.map.dynmap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.dynmap.markers.AreaMarker;
import org.dynmap.markers.MarkerAPI;
import org.dynmap.markers.MarkerSet;
import org.junit.jupiter.api.Test;
import org.misqzy.controlmap.core.geometry.Footprint;
import org.misqzy.controlmap.core.geometry.Footprint.Point;
import org.misqzy.controlmap.core.model.AreaMarkerData;
import org.misqzy.controlmap.core.model.ColorRgba;
import org.misqzy.controlmap.core.model.FrameMetadata;
import org.misqzy.controlmap.core.model.HeightMode;
import org.misqzy.controlmap.core.model.LayerDescriptor;
import org.misqzy.controlmap.core.model.ReferencePoint;
import org.misqzy.controlmap.core.model.RenderFrame;
import org.misqzy.controlmap.core.model.RenderedLayer;
import org.misqzy.controlmap.core.model.WorldRef;

class DynmapPlatformModuleTest {
    @Test
    void buildsDynmapSetAndCollisionFreeIconIdentifiers() {
        var module = new DynmapPlatformModule();
        assertEquals("dynmap", module.id());
        assertEquals("Dynmap", module.displayName());
        assertEquals("controlmap.towny.towns", DynmapPlatformModule.setId("towny.towns"));
        assertEquals("cm_town-level-city", DynmapPlatformModule.iconId("town-level-City"));
        assertNotEquals(DynmapPlatformModule.iconId("иконка1"), DynmapPlatformModule.iconId("иконка2"));
    }

    @Test
    void splitsHolesAppliesHeightModesCachesUnchangedLayersAndCleansUpOnDisable() {
        var createdSets = new HashMap<String, MarkerSet>();
        var createdAreas = new HashMap<String, double[]>();
        var areaUpdates = new AtomicInteger();
        var deletedSets = new HashSet<String>();

        MarkerAPI markerApi = (MarkerAPI) Proxy.newProxyInstance(
                MarkerAPI.class.getClassLoader(),
                new Class<?>[]{MarkerAPI.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getMarkerSet" -> createdSets.get(args[0]);
                    case "createMarkerSet" -> {
                        String setId = (String) args[0];
                        var areaMap = new HashMap<String, AreaMarker>();
                        MarkerSet set = (MarkerSet) Proxy.newProxyInstance(
                                MarkerSet.class.getClassLoader(),
                                new Class<?>[]{MarkerSet.class},
                                (p, m, a) -> switch (m.getName()) {
                                    case "findAreaMarker" -> areaMap.get(a[0]);
                                    case "createAreaMarker" -> {
                                        String id = (String) a[0];
                                        areaUpdates.incrementAndGet();
                                        double[] range = new double[2];
                                        createdAreas.put(id, range);
                                        AreaMarker am = (AreaMarker) Proxy.newProxyInstance(
                                                AreaMarker.class.getClassLoader(),
                                                new Class<?>[]{AreaMarker.class},
                                                (ap, amMethod, amArgs) -> switch (amMethod.getName()) {
                                                    case "getMarkerID" -> id;
                                                    case "hashCode" -> id.hashCode();
                                                    case "equals" -> ap == amArgs[0];
                                                    case "toString" -> id;
                                                    case "setRangeY" -> {
                                                        range[0] = (Double) amArgs[0];
                                                        range[1] = (Double) amArgs[1];
                                                        yield null;
                                                    }
                                                    case "deleteMarker" -> {
                                                        areaMap.remove(id);
                                                        yield null;
                                                    }
                                                    default -> null;
                                                });
                                        areaMap.put(id, am);
                                        yield am;
                                    }
                                    case "getAreaMarkers" -> Set.copyOf(areaMap.values());
                                    case "getMarkers" -> Set.of();
                                    case "deleteMarkerSet" -> {
                                        deletedSets.add(setId);
                                        createdSets.remove(setId);
                                        yield null;
                                    }
                                    default -> null;
                                });
                        createdSets.put(setId, set);
                        yield set;
                    }
                    default -> null;
                });

        var world = new WorldRef(UUID.randomUUID(), "world");
        var descriptor = new LayerDescriptor("towny.towns", "towny", "basic", "Towns", false, 10, 10, Map.of());
        var donut = new Footprint(
                List.of(new Point(0, 0), new Point(0, 30), new Point(30, 30), new Point(30, 0)),
                List.of(List.of(new Point(10, 10), new Point(10, 20), new Point(20, 20), new Point(20, 10))));
        var area = AreaMarkerData.builder()
                .id("town-1").label("Alpha").detailHtml("<b>Alpha</b>").multiLocaleHtml("<b>Alpha</b>")
                .footprints(List.of(donut))
                .lineColor(new ColorRgba(0x112233, 1.0f)).lineWidth(2)
                .fillColor(new ColorRgba(0x112233, 0.25f))
                .heightMode(HeightMode.SPAWN).yLevel(64).heightOffset(1.0f).depthTest(false).listed(false)
                .referencePoints(List.of(new ReferencePoint(15, 70, 15)))
                .build();
        var metadata = new FrameMetadata(List.of(descriptor), Map.of(), Map.of(), Map.of(), false);
        var frame = new RenderFrame(metadata, Map.of(world, Map.of(descriptor.id(),
                new RenderedLayer(descriptor, Map.of("town-1", area), Map.of()))));

        var backend = new DynmapBackend();
        backend.publishWithApi(markerApi, frame);
        assertTrue(createdAreas.size() >= 2);
        createdAreas.values().forEach(range -> {
            assertEquals(71.0, range[0], 0.01);
            assertEquals(71.0, range[1], 0.01);
        });

        int countAfterFirst = areaUpdates.get();
        // Second identical publish is skipped by dirty-checking.
        backend.publishWithApi(markerApi, frame);
        assertEquals(countAfterFirst, areaUpdates.get());

        backend.cleanupWithApi(markerApi);
        assertTrue(deletedSets.contains("controlmap.towny.towns"));
    }
}
