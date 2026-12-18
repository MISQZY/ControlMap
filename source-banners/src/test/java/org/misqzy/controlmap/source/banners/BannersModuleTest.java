package org.misqzy.controlmap.source.banners;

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

import org.bukkit.Material;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.misqzy.controlmap.core.model.WorldRef;
import org.misqzy.controlmap.core.module.LocalizationBundle;

class BannersModuleTest {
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
    void persistsAndRendersBannersAndMapSigns() throws Exception {
        var settings = BannersSettings.load(tempDir, STUB_LOC, Set.of());
        assertEquals(12, settings.bannerAnchorX());
        assertEquals(24, settings.bannerAnchorY());
        assertTrue(settings.matchesSignTag("[MAP]"));
        assertTrue(settings.matchesSignTag(" [controlmap] "));
        assertFalse(settings.matchesSignTag("hello"));
        assertEquals("light_blue", BannersSourceBackend.extractBannerColor(Material.LIGHT_BLUE_WALL_BANNER));

        var world = new WorldRef(UUID.randomUUID(), "earth.v2");
        UUID owner = UUID.randomUUID();
        var banner = new BannerMarker(BannerMarker.blockId("earth.v2", 10, 64, -5),
                BannerMarker.Kind.BANNER, world, 10, 64, -5, "North Harbor", null, "red", owner, "Steve");
        var sign = new BannerMarker(BannerMarker.blockId("earth.v2", 20, 65, 12),
                BannerMarker.Kind.SIGN, world, 20, 65, 12, "Trading Post", "Open 24/7", null, owner, "Steve");
        assertEquals("earth_v2_10_64_-5", banner.id());

        var storage = new BannerStorage(tempDir, null);
        storage.save(List.of(banner, sign));
        List<BannerMarker> reloaded = storage.load();
        assertEquals(2, reloaded.size());

        var renderer = new BannersFrameRenderer(settings);
        var rendered = renderer.render(reloaded);
        var layer = rendered.get(world).get(BannersFrameRenderer.LAYER_ID);
        assertNotNull(layer);
        assertEquals(2, layer.points().size());

        var bannerPoint = layer.points().get(banner.id() + "." + BannersFrameRenderer.BANNER_ICON_KEY + ".0");
        assertNotNull(bannerPoint);
        assertEquals("North Harbor", bannerPoint.label());
        assertTrue(bannerPoint.detailHtml().contains("red"));

        var signPoint = layer.points().get(sign.id() + "." + BannersFrameRenderer.SIGN_ICON_KEY + ".0");
        assertNotNull(signPoint);
        assertEquals("Trading Post", signPoint.label());
        assertTrue(signPoint.detailHtml().contains("Open 24/7"));

        // Renderer cache must hit regardless of marker iteration order.
        var renderedReversed = renderer.render(List.of(sign, banner));
        org.junit.jupiter.api.Assertions.assertSame(rendered, renderedReversed);
        assertFalse(settings.matchesSignTag(null));
    }

    @Test
    void sanitizesBlankSignTagsInvalidIconPathsAndExtremeDimensions() throws Exception {
        java.nio.file.Files.writeString(tempDir.resolve("config.yaml"), """
                config-version: 1
                signs:
                  tags:
                    - "   "
                    - ""
                layer:
                  banner-icon:
                    path: "../escape.png"
                    width: 9999
                    height: -5
                  sign-icon:
                    path: "control-map/banners/sign.png?bad=1"
                """);
        var settings = BannersSettings.load(tempDir, STUB_LOC, Set.of());
        assertTrue(settings.matchesSignTag("[map]"));
        assertTrue(settings.matchesSignTag("[controlmap]"));
        assertEquals("control-map/banners/banner.png", settings.bannerIconPath());
        assertEquals("control-map/banners/sign.png", settings.signIconPath());
        assertEquals(512, settings.bannerWidth());
        assertEquals(0, settings.bannerHeight());
    }

    @Test
    void persistsBannersToSqliteAndAutoImportsYaml() throws Exception {
        assertTrue(SqliteBannerStorage.isDriverAvailable());
        assertEquals("sqlite", BannersSettings.normalizeStorageBackend("sqlite"));
        assertEquals("yaml", BannersSettings.normalizeStorageBackend("yaml"));

        var world = new WorldRef(UUID.randomUUID(), "world");
        UUID owner = UUID.randomUUID();
        var banner = new BannerMarker(BannerMarker.blockId("world", 10, 64, -5),
                BannerMarker.Kind.BANNER, world, 10, 64, -5, "Harbor", null, "blue", owner, "Alex");
        var sign = new BannerMarker(BannerMarker.blockId("world", 20, 65, 12),
                BannerMarker.Kind.SIGN, world, 20, 65, 12, "Market", "Open daily", null, owner, "Alex");

        var yaml = new BannerStorage(tempDir, null);
        yaml.save(List.of(banner, sign));

        var sqlite = new SqliteBannerStorage(tempDir, null);
        List<BannerMarker> imported = sqlite.load();
        assertEquals(2, imported.size());
        assertEquals("Open daily", imported.stream()
                .filter(m -> m.kind() == BannerMarker.Kind.SIGN)
                .findFirst().orElseThrow().description());

        sqlite.save(List.of(banner));
        List<BannerMarker> updated = sqlite.load();
        assertEquals(1, updated.size());
        assertEquals("blue", updated.getFirst().color());
    }
}
