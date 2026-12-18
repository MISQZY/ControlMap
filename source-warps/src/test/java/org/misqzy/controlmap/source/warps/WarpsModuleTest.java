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
    }
}
