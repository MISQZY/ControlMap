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

    @Test
    void retriesPointMarkerIconAfterDefaultFallbackAndPrunesObsoleteIcons() {
        var sets = new HashMap<String, MarkerSet>();
        var icons = new HashMap<String, org.dynmap.markers.MarkerIcon>();
        var deletedIcons = new HashSet<String>();
        var markerAssignedIcon = new HashMap<String, String>();

        java.util.function.Function<String, org.dynmap.markers.MarkerIcon> makeIcon = id ->
                (org.dynmap.markers.MarkerIcon) Proxy.newProxyInstance(
                        org.dynmap.markers.MarkerIcon.class.getClassLoader(),
                        new Class<?>[]{org.dynmap.markers.MarkerIcon.class},
                        (p, m, a) -> switch (m.getName()) {
                            case "getMarkerIconID" -> id;
                            case "deleteIcon" -> {
                                deletedIcons.add(id);
                                icons.remove(id);
                                yield null;
                            }
                            default -> null;
                        });
        icons.put("default", makeIcon.apply("default"));

        MarkerAPI markerApi = (MarkerAPI) Proxy.newProxyInstance(
                MarkerAPI.class.getClassLoader(),
                new Class<?>[]{MarkerAPI.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getMarkerSet" -> sets.get(args[0]);
                    case "getMarkerIcon" -> icons.get(args[0]);
                    case "createMarkerIcon" -> {
                        String iconId = (String) args[0];
                        var created = makeIcon.apply(iconId);
                        icons.put(iconId, created);
                        yield created;
                    }
                    case "createMarkerSet" -> {
                        String setId = (String) args[0];
                        var pointMap = new HashMap<String, org.dynmap.markers.Marker>();
                        MarkerSet set = (MarkerSet) Proxy.newProxyInstance(
                                MarkerSet.class.getClassLoader(),
                                new Class<?>[]{MarkerSet.class},
                                (p, m, a) -> switch (m.getName()) {
                                    case "findMarker" -> pointMap.get(a[0]);
                                    case "createMarker" -> {
                                        String id = (String) a[0];
                                        var ic = (org.dynmap.markers.MarkerIcon) a[7];
                                        markerAssignedIcon.put(id, ic.getMarkerIconID());
                                        var marker = (org.dynmap.markers.Marker) Proxy.newProxyInstance(
                                                org.dynmap.markers.Marker.class.getClassLoader(),
                                                new Class<?>[]{org.dynmap.markers.Marker.class},
                                                (mp, mm, ma) -> switch (mm.getName()) {
                                                    case "getMarkerID" -> id;
                                                    case "hashCode" -> id.hashCode();
                                                    case "equals" -> mp == ma[0];
                                                    case "toString" -> id;
                                                    case "setMarkerIcon" -> {
                                                        markerAssignedIcon.put(id, ((org.dynmap.markers.MarkerIcon) ma[0]).getMarkerIconID());
                                                        yield true;
                                                    }
                                                    case "deleteMarker" -> {
                                                        pointMap.remove(id);
                                                        yield null;
                                                    }
                                                    default -> null;
                                                });
                                        pointMap.put(id, marker);
                                        yield marker;
                                    }
                                    case "getAreaMarkers" -> Set.of();
                                    case "getMarkers" -> Set.copyOf(pointMap.values());
                                    default -> null;
                                });
                        sets.put(setId, set);
                        yield set;
                    }
                    default -> null;
                });

        var world = new WorldRef(UUID.randomUUID(), "world");
        var descriptor = new LayerDescriptor("poi.statue", "poi", "poi", "Statues", false, 50, 50, Map.of());
        var iconSpec = new org.misqzy.controlmap.core.model.IconSpec("statue", "control-map/poi/statue.png", 16, 32, 32, 32);
        var point = new org.misqzy.controlmap.core.model.PointMarkerData(
                "statue-1", 10, 64, 20, iconSpec, "Hero", "<b>Hero</b>", "<b>Hero</b>");
        var layer = new RenderedLayer(descriptor, Map.of(), Map.of(point.id(), point));
        var metadata = new FrameMetadata(List.of(descriptor), Map.of(iconSpec.key(), iconSpec), Map.of(), Map.of(), false);
        var frame = new RenderFrame(metadata, Map.of(world, Map.of(descriptor.id(), layer)));

        var backend = new DynmapBackend();
        // First publish without icon bytes -> falls back to "default".
        var preparedNoIcon = backend.prepareAsync(frame);
        backend.publishPreparedWithApi(markerApi, preparedNoIcon);
        assertEquals("default", markerAssignedIcon.get("world.statue-1"));

        // Second publish with the same layer state but real icon bytes -> MUST update marker to custom icon!
        var preparedWithIcon = new DynmapBackend.PreparedFrame(
                preparedNoIcon.metadata(),
                preparedNoIcon.layers(),
                Map.of(iconSpec.path(), new byte[]{1, 2, 3})
        );
        backend.publishPreparedWithApi(markerApi, preparedWithIcon);
        assertEquals("cm_statue", markerAssignedIcon.get("world.statue-1"));

        // Removing the icon from metadata prunes it from Dynmap.
        var emptyMeta = new FrameMetadata(List.of(descriptor), Map.of(), Map.of(), Map.of(), false);
        var emptyPrepared = new DynmapBackend.PreparedFrame(emptyMeta, Map.of(), Map.of());
        backend.publishPreparedWithApi(markerApi, emptyPrepared);
        assertTrue(deletedIcons.contains("cm_statue"));
    }
}
