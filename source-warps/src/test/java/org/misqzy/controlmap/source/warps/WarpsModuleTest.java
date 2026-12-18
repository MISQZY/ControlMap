package org.misqzy.controlmap.source.warps;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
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

class WarpsModuleTest {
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
    void filtersIgnoredWarpsAndRendersMarkers() throws Exception {
        Files.writeString(tempDir.resolve("config.yaml"), """
                toolbar-button: true
                ignored-warps:
                  - 'admin_*'
                ignored-worlds:
                  - 'world_the_end'
                layer:
                  name: 'Custom Warps Layer'
                """);
        var settings = WarpsSettings.load(tempDir, STUB_LOC, Set.of());
        assertEquals("Custom Warps Layer", settings.layerName());
        assertEquals(13, settings.anchorX());
        assertEquals(26, settings.anchorY());
        var renderer = new WarpsFrameRenderer(settings);
        var world = new WorldRef(UUID.randomUUID(), "world");
        var end = new WorldRef(UUID.randomUUID(), "world_the_end");

        var rendered = renderer.render(List.of(
                new WarpSnapshot("spawn", "EssentialsX", world, 0, 64, 0, "Main spawn"),
                new WarpSnapshot("admin_secret", "EssentialsX", world, 10, 64, 10, null),
                new WarpSnapshot("end_portal", "HuskHomes", end, 5, 64, 5, null)
        ));

        var layer = rendered.get(world).get(WarpsFrameRenderer.LAYER_ID);
        assertNotNull(layer);
        assertEquals(1, layer.points().size());
        var point = layer.points().values().iterator().next();
        assertEquals("spawn", point.label());
        assertTrue(point.detailHtml().contains("Main spawn"));
        assertTrue(point.detailHtml().contains("EssentialsX"));
        assertFalse(rendered.containsKey(end));

        assertTrue(WarpsSourceBackend.isWarpMutationCommand("/setwarp market"));
        assertTrue(WarpsSourceBackend.isWarpMutationCommand("/esetwarp market"));
        assertTrue(WarpsSourceBackend.isWarpMutationCommand("/cmi setwarp arena"));
        assertTrue(WarpsSourceBackend.isWarpMutationCommand("/cmi removewarp arena"));
        assertTrue(WarpsSourceBackend.isWarpMutationCommand("essentials:delwarp old"));
        assertFalse(WarpsSourceBackend.isWarpMutationCommand("/warp market"));
        assertFalse(WarpsSourceBackend.isWarpMutationCommand("/setwarp"));
        assertFalse(WarpsSourceBackend.isWarpMutationCommand("/cmi setwarp"));
    }

    @Test
    void filtersCrossServerHuskHomesWarpsHiddenCmiWarpsAndAvoidsPointIdCollisions() throws Exception {
        var world = new WorldRef(UUID.randomUUID(), "world");
        record FakeWorld(String name) {
            public String getName() { return name; }
        }
        record FakeHuskWarp(String name, String server, FakeWorld world, double x, double y, double z) {
            public String getName() { return name; }
            public String getServer() { return server; }
            public FakeWorld getWorld() { return world; }
            public double getX() { return x; }
            public double getY() { return y; }
            public double getZ() { return z; }
        }
        var parsed = WarpsSourceBackend.parseHuskHomesWarps(
                List.of(
                        new FakeHuskWarp("§aLocalWarp", "survival", new FakeWorld("world"), 1, 64, 2),
                        new FakeHuskWarp("RemoteWarp", "creative", new FakeWorld("world"), 3, 64, 4)
                ),
                Map.of("world", world),
                "survival"
        );
        assertEquals(1, parsed.size());
        assertEquals("LocalWarp", parsed.getFirst().name());

        // Hidden CMI warp and nameless CMI warp are skipped.
        Object hiddenCmi = new Object() {
            public boolean isHidden() { return true; }
            public String getName() { return "secret"; }
        };
        assertEquals(null, WarpsSourceBackend.mapCmiWarp("secret", hiddenCmi));

        Object namelessCmi = new Object() {
            public boolean isHidden() { return false; }
            public String getName() { return null; }
        };
        assertEquals(null, WarpsSourceBackend.mapCmiWarp(null, namelessCmi));

        // Distinct warp names that sanitize identically must produce distinct point IDs, and cache hits regardless of order.
        var settings = WarpsSettings.load(tempDir, STUB_LOC, Set.of());
        var renderer = new WarpsFrameRenderer(settings);
        var w1 = new WarpSnapshot("warp-1", "EssentialsX", world, 1, 64, 1, null);
        var w2 = new WarpSnapshot("warp_1", "EssentialsX", world, 2, 64, 2, null);
        var first = renderer.render(List.of(w1, w2));
        assertEquals(2, first.get(world).get(WarpsFrameRenderer.LAYER_ID).points().size());
        org.junit.jupiter.api.Assertions.assertSame(first, renderer.render(List.of(w2, w1)));
    }
}
