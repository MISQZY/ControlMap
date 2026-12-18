package org.misqzy.controlmap.source.worldguard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.misqzy.controlmap.core.geometry.Footprint;
import org.misqzy.controlmap.core.geometry.Footprint.Point;
import org.misqzy.controlmap.core.model.HeightMode;
import org.misqzy.controlmap.core.model.WorldRef;
import org.misqzy.controlmap.core.module.LocalizationBundle;

class WorldGuardModuleTest {
    @TempDir
    Path tempDir;

    private static final LocalizationBundle STUB_LOCALIZATION = new LocalizationBundle() {
        @Override public String activeLocale() { return "en"; }
        @Override public Optional<String> findText(String key) { return Optional.empty(); }
        @Override public String text(String key, String fallback) { return fallback; }
        @Override public Map<String, String> translations(String key) { return Map.of(); }
        @Override public Map<String, String> section(String path) { return Map.of(); }
        @Override public Map<String, Map<String, String>> sectionTranslations(String path) { return Map.of(); }
    };

    @Test
    void loadsDefaultsFiltersFlagsAndRendersCuboidAndExtrudedPvpRegions() throws Exception {
        WorldGuardSettings settings = WorldGuardSettings.load(tempDir, STUB_LOCALIZATION, Set.of("world_nether"));
        assertTrue(settings.isRegionIgnored("__global__"));
        assertFalse(settings.isRegionIgnored("spawn"));
        assertTrue(settings.layers().containsKey("regions"));
        assertTrue(settings.layers().containsKey("pvp-zones"));

        var renderer = new WorldGuardFrameRenderer(settings);
        var world = new WorldRef(UUID.randomUUID(), "world");
        var rect = new Footprint(List.of(new Point(0, 0), new Point(0, 32), new Point(32, 32), new Point(32, 0)), List.of());

        var spawn = new WorldGuardRegionSnapshot(world, "spawn", "cuboid", 10, 60, 120, rect,
                List.of("Admin"), List.of(), Map.of("pvp", "deny"));
        var arena = new WorldGuardRegionSnapshot(world, "arena", "polygon", 5, 50, 90, rect,
                List.of("Builder"), List.of("Mod"), Map.of("pvp", "allow"));

        var snapshots = List.of(spawn, arena);
        var rendered = renderer.render(snapshots);

        var allRegions = rendered.get(world).get("worldguard.regions");
        assertNotNull(allRegions);
        assertEquals(2, allRegions.areas().size());
        assertTrue(allRegions.areas().get("spawn").detailHtml().contains("Owners: Admin"));

        var pvpLayer = rendered.get(world).get("worldguard.pvp-zones");
        assertNotNull(pvpLayer);
        assertEquals(1, pvpLayer.areas().size());
        var arenaMarker = pvpLayer.areas().get("arena");
        assertEquals(HeightMode.EXTRUDE, arenaMarker.heightMode());
        assertEquals(50.0f, arenaMarker.yLevel());
        assertEquals(41.0f, arenaMarker.heightOffset());
        assertEquals("PvP · arena", arenaMarker.label());

        // Cached reference reuse when region list is unchanged.
        assertSame(rendered, renderer.render(snapshots));
    }

    @Test
    void respectsDeletedLayersHandlesNaNWildcardsAndDebugLookup() throws Exception {
        java.nio.file.Files.writeString(tempDir.resolve("config.yaml"), """
                toolbar-button: false
                ignored-regions:
                  - 'admin_*'
                  - 'temp?'
                layers:
                  custom:
                    name: Custom Layer
                    height:
                      mode: fixed
                      level: .NaN
                      offset: .Inf
                    style:
                      color-source: owner
                      line:
                        color: '#FF0000'
                        opacity: .NaN
                      fill:
                        color: 'invalid'
                    include-regions:
                      - 'zone.*'
                    exclude-regions:
                      - 'zone.secret'
                    marker-label: '{region}'
                    popup: '<b>{id}</b>'
                """);
        WorldGuardSettings settings = WorldGuardSettings.load(tempDir, STUB_LOCALIZATION, Set.of());
        assertFalse(settings.toolbarButton());
        assertEquals(Set.of("custom"), settings.layers().keySet());
        assertTrue(settings.isRegionIgnored("admin_spawn"));
        assertTrue(settings.isRegionIgnored("temp1"));
        assertFalse(settings.isRegionIgnored("temp12"));

        var layerCfg = settings.layers().get("custom");
        assertEquals(64.0f, layerCfg.yLevel());
        assertEquals(0.2f, layerCfg.heightOffset());
        assertEquals(1.0f, layerCfg.lineColor().opacity());

        var world = new WorldRef(UUID.randomUUID(), "world");
        var rect = new Footprint(List.of(new Point(0, 0), new Point(0, 10), new Point(10, 10), new Point(10, 0)), List.of());
        var included = new WorldGuardRegionSnapshot(world, "zone.alpha", "cuboid", 1, 0, 64, rect,
                List.of("Steve"), List.of(), Map.of());
        var excluded = new WorldGuardRegionSnapshot(world, "zone.secret", "cuboid", 1, 0, 64, rect,
                List.of("Steve"), List.of(), Map.of());
        assertTrue(layerCfg.matches(included));
        assertFalse(layerCfg.matches(excluded));

        var rendered = new WorldGuardFrameRenderer(settings).render(List.of(included, excluded));
        var area = rendered.get(world).get("worldguard.custom").areas().get("zone.alpha");
        assertEquals("zone.alpha", area.label());

        assertTrue(WorldGuardSourceBackend.isRegionMutationCommand("/rg define spawn"));
        assertTrue(WorldGuardSourceBackend.isRegionMutationCommand("rg -w world define spawn"));
        assertTrue(WorldGuardSourceBackend.isRegionMutationCommand("region flag arena pvp allow"));
        assertTrue(WorldGuardSourceBackend.isRegionMutationCommand("/worldguard:rg remove old"));
        assertTrue(WorldGuardSourceBackend.isRegionMutationCommand("/rg addmem arena Steve"));
        assertTrue(WorldGuardSourceBackend.isRegionMutationCommand("/wg reload"));
        assertFalse(WorldGuardSourceBackend.isRegionMutationCommand("/rg info spawn"));
        assertFalse(WorldGuardSourceBackend.isRegionMutationCommand("/rg list"));
        assertFalse(WorldGuardSourceBackend.isRegionMutationCommand("/town new alpha"));

        // Reject javascript:/data: center-icon schemes and hide *-group flags by default.
        assertTrue(settings.isFlagHidden("pvp-group"));
        java.nio.file.Files.writeString(tempDir.resolve("config.yaml"), """
                layers:
                  bad:
                    center-icon:
                      icon: 'javascript:alert(1)'
                """);
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> WorldGuardSettings.load(tempDir, STUB_LOCALIZATION, Set.of()));
    }

    @Test
    void honorsCustomControlMapFlagsAndRendersRegionCenterIcons() throws Exception {
        java.nio.file.Files.writeString(tempDir.resolve("config.yaml"), """
                layers:
                  arenas:
                    name: Arenas
                    height:
                      mode: fixed
                      level: 64
                    style:
                      color-source: fixed
                      line:
                        color: '#112233'
                        opacity: 1.0
                      fill:
                        color: '#112233'
                        opacity: 0.25
                    center-icon:
                      icon: 'control-map/poi/landmark.png'
                      anchor-x: 16
                      anchor-y: 32
                      width: 24
                      height: 24
                    marker-label: '{name}'
                    popup: '<b>{name}</b>{{#flags}}<br>{flags}{{/flags}}'
                """);
        WorldGuardSettings settings = WorldGuardSettings.load(tempDir, STUB_LOCALIZATION, Set.of());
        var renderer = new WorldGuardFrameRenderer(settings);
        assertTrue(renderer.declaredIcons().containsKey("wg-arenas-center"));

        var world = new WorldRef(UUID.randomUUID(), "world");
        var rect = new Footprint(List.of(new Point(0, 0), new Point(0, 20), new Point(20, 20), new Point(20, 0)), List.of());
        var hidden = new WorldGuardRegionSnapshot(world, "secret", "cuboid", 1, 0, 64, rect,
                List.of(), List.of(), Map.of("controlmap-hidden", "ALLOW"));
        var styled = new WorldGuardRegionSnapshot(world, "arena1", "cuboid", 1, 0, 64, rect,
                List.of(), List.of(), Map.of("controlmap-color", "#FFAA00", "controlmap-label", "Grand Arena",
                "greeting", "Welcome!", "pvp", "DENY"));

        var rendered = renderer.render(List.of(hidden, styled));
        var layer = rendered.get(world).get("worldguard.arenas");
        assertNotNull(layer);
        assertFalse(layer.areas().containsKey("secret"));
        var area = layer.areas().get("arena1");
        assertNotNull(area);
        assertEquals("Grand Arena", area.label());
        assertEquals(0xFFAA00, area.lineColor().rgb());
        assertEquals(0xFFAA00, area.fillColor().rgb());
        assertFalse(area.detailHtml().contains("controlmap-color"));
        assertFalse(area.detailHtml().contains("controlmap-label"));
        assertFalse(area.detailHtml().contains("greeting"));
        assertTrue(area.detailHtml().contains("pvp: DENY"));

        var centerPoint = layer.points().get("arena1.wg-arenas-center.0");
        assertNotNull(centerPoint);
        assertFalse(centerPoint.listed());
        assertEquals(10.0, centerPoint.x(), 0.01);
        assertEquals(10.0, centerPoint.z(), 0.01);
        assertEquals("Grand Arena", centerPoint.label());
        assertEquals("control-map/poi/landmark.png", centerPoint.icon().path());
    }
}
