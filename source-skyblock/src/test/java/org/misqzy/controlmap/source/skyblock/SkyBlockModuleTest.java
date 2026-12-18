package org.misqzy.controlmap.source.skyblock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.misqzy.controlmap.core.model.WorldRef;
import org.misqzy.controlmap.core.module.LocalizationBundle;

class SkyBlockModuleTest {
    @TempDir
    Path tempDir;

    private static final LocalizationBundle STUB_LOC = new LocalizationBundle() {
        @Override public String activeLocale() { return "en"; }
        @Override public Optional<String> findText(String key) { return Optional.empty(); }
        @Override public String text(String key, String fallback) { return fallback; }
        @Override public Map<String, String> translations(String key) { return Map.of(); }
        @Override public Map<String, String> section(String path) { return Map.of(); }
        @Override public Map<String, Map<String, String>> sectionTranslations(String path) { return Map.of(); }
    };

    @Test
    void rendersIslandPolygonAndUnlistedCenterIcon() throws Exception {
        var settings = SkyBlockSettings.load(tempDir, STUB_LOC, Set.of());
        assertEquals(13, settings.anchorX());
        assertEquals(26, settings.anchorY());
        var renderer = new SkyBlockFrameRenderer(settings);
        var world = new WorldRef(UUID.randomUUID(), "bskyblock_world");

        var island = new SkyBlockIslandSnapshot(
                "ssb-1", "SuperiorSkyblock2", world, "Cloud Haven", "Alice",
                List.of("Alice", "Bob"), -50, -50, 50, 50, 0, 100, 0, "420", "15000"
        );
        var rendered = renderer.render(List.of(island));
        var layer = rendered.get(world).get(SkyBlockFrameRenderer.LAYER_ID);
        assertNotNull(layer);
        assertEquals(1, layer.areas().size());
        var area = layer.areas().get("ssb-1");
        assertEquals("Cloud Haven", area.label());
        assertTrue(area.detailHtml().contains("420"));
        assertTrue(area.detailHtml().contains("15000"));
        assertTrue(area.detailHtml().contains("Alice, Bob"));

        var center = layer.points().get("ssb-1." + SkyBlockFrameRenderer.ICON_KEY + ".0");
        assertNotNull(center);
        assertFalse(center.listed());
        assertEquals("control-map/skyblock/island.png", center.icon().path());

        assertFalse(SkyBlockSourceBackend.isIslandMutationCommand("/is"));
        assertFalse(SkyBlockSourceBackend.isIslandMutationCommand("/island"));
        assertTrue(SkyBlockSourceBackend.isIslandMutationCommand("/is create"));
        assertTrue(SkyBlockSourceBackend.isIslandMutationCommand("/is team invite Bob"));
        assertTrue(SkyBlockSourceBackend.isIslandMutationCommand("/bsb rename Cloud"));
        assertFalse(SkyBlockSourceBackend.isIslandMutationCommand("/is home"));
    }

    @Test
    void handlesBentoBoxBoundsSpawnFilterBigDecimalFormatAndFixedCenterIconY() throws Exception {
        // Fixed height mode must place center icon at yLevel + heightOffset.
        java.nio.file.Files.writeString(tempDir.resolve("config.yaml"), """
                layer:
                  height:
                    mode: fixed
                    level: 72.0
                    offset: 1.5
                """);
        var settings = SkyBlockSettings.load(tempDir, STUB_LOC, Set.of());
        var renderer = new SkyBlockFrameRenderer(settings);
        var worldRef = new WorldRef(UUID.randomUUID(), "sky_world");
        var island1 = new SkyBlockIslandSnapshot("bb-1", "BentoBox", worldRef, "Sky", "Alice",
                List.of("Bob"), -50, -50, 50, 50, 0, 120, 0, "10", "5000");
        var island2 = new SkyBlockIslandSnapshot("bb-2", "BentoBox", worldRef, "Sky2", "Carl",
                List.of(), 100, 100, 200, 200, 150, 90, 150, null, null);

        var rendered = renderer.render(List.of(island1, island2));
        var center = rendered.get(worldRef).get(SkyBlockFrameRenderer.LAYER_ID)
                .points().get("bb-1." + SkyBlockFrameRenderer.ICON_KEY + ".0");
        assertNotNull(center);
        assertEquals(73.5, center.y(), 0.001);
        org.junit.jupiter.api.Assertions.assertSame(rendered, renderer.render(List.of(island2, island1)));

        // BigDecimal stats must not emit scientific notation or trailing zeros.
        assertEquals("15000", SkyBlockSourceBackend.formatNumericStat(new java.math.BigDecimal("1.500E+4")));
        assertEquals("42.5", SkyBlockSourceBackend.formatNumericStat(new java.math.BigDecimal("42.5000")));

        // BentoBox spawn / unowned islands filtered; BoundingBox used without adding +1; owner excluded from members.
        UUID worldId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        UUID memberId = UUID.randomUUID();
        org.bukkit.World worldProxy = (org.bukkit.World) java.lang.reflect.Proxy.newProxyInstance(
                org.bukkit.World.class.getClassLoader(),
                new Class<?>[]{org.bukkit.World.class},
                (p, m, a) -> switch (m.getName()) {
                    case "getUID" -> worldId;
                    case "getName" -> "sky_world";
                    default -> null;
                });

        Object spawnIsland = new Object() {
            public boolean isSpawn() { return true; }
            public org.bukkit.World getWorld() { return worldProxy; }
        };
        assertEquals(null, SkyBlockSourceBackend.captureBentoBoxIsland(spawnIsland));

        Object normalBento = new Object() {
            public boolean isDeleted() { return false; }
            public boolean isPurged() { return false; }
            public boolean isSpawn() { return false; }
            public boolean isUnowned() { return false; }
            public org.bukkit.World getWorld() { return worldProxy; }
            public org.bukkit.util.BoundingBox getProtectionBoundingBox() {
                return new org.bukkit.util.BoundingBox(-50, 0, -50, 50, 256, 50);
            }
            public String getUniqueId() { return "is-42"; }
            public UUID getOwner() { return ownerId; }
            public String getName() { return "§bMy Island"; }
            public Set<UUID> getMemberSet() { return Set.of(ownerId, memberId); }
        };
        var captured = SkyBlockSourceBackend.captureBentoBoxIsland(normalBento);
        assertNotNull(captured);
        assertEquals(-50.0, captured.minX());
        assertEquals(50.0, captured.maxX());
        assertEquals("My Island", captured.rawName());
        assertEquals(List.of(memberId), captured.memberUuids());
    }
}
