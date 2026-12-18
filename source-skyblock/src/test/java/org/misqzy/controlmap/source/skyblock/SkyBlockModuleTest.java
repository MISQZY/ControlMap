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

        assertTrue(SkyBlockSourceBackend.isIslandMutationCommand("/is"));
        assertTrue(SkyBlockSourceBackend.isIslandMutationCommand("/is create"));
        assertTrue(SkyBlockSourceBackend.isIslandMutationCommand("/is team invite Bob"));
        assertTrue(SkyBlockSourceBackend.isIslandMutationCommand("/bsb rename Cloud"));
        assertFalse(SkyBlockSourceBackend.isIslandMutationCommand("/is home"));
    }
}
