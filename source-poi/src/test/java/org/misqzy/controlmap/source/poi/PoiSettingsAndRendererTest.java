package org.misqzy.controlmap.source.poi;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
import org.misqzy.controlmap.source.poi.config.PoiSettings;
import org.misqzy.controlmap.source.poi.model.PoiMarker;
import org.misqzy.controlmap.source.poi.render.PoiFrameRenderer;

class PoiSettingsAndRendererTest {
    @TempDir
    Path tempDir;

    private static final LocalizationBundle STUB_LOCALIZATION = new LocalizationBundle() {
        @Override public String activeLocale() { return "en"; }
        @Override public Set<String> availableLocales() { return Set.of("en", "ru"); }
        @Override public Optional<String> findText(String key) {
            return switch (key) {
                case "poi.types.statue.name" -> Optional.of("Statue");
                case "poi.types.statue.layer" -> Optional.of("Statues");
                case "poi.types.statue.popup" -> Optional.of("<strong>{name}</strong><br>{type}<br>Owner: {owner}");
                default -> Optional.empty();
            };
        }
        @Override public String text(String key, String fallback) { return findText(key).orElse(fallback); }
        @Override public Map<String, String> translations(String key) {
            return switch (key) {
                case "poi.types.statue.name" -> Map.of("en", "Statue", "ru", "Статуя");
                case "poi.types.statue.layer" -> Map.of("en", "Statues", "ru", "Статуи");
                case "poi.types.statue.popup" -> Map.of(
                        "en", "<strong>{name}</strong><br>{type}<br>Owner: {owner}",
                        "ru", "<strong>{name}</strong><br>{type}<br>Владелец: {owner}");
                default -> Map.of();
            };
        }
        @Override public Map<String, String> section(String path) { return Map.of(); }
        @Override public Map<String, Map<String, String>> sectionTranslations(String path) { return Map.of(); }
    };

    @Test
    void loadsDefaultTypesAndRendersMultiLocalePoiLayers() throws Exception {
        PoiSettings settings = PoiSettings.load(tempDir, STUB_LOCALIZATION, Set.of("world_the_end"));
        assertTrue(settings.types().containsKey("statue"));
        assertTrue(settings.types().containsKey("landmark"));
        assertTrue(settings.types().get("statue").supportsMultipleIcons());

        var renderer = new PoiFrameRenderer(settings);
        assertTrue(renderer.declaredIcons().containsKey("poi-statue-golden"));

        UUID worldId = UUID.randomUUID();
        var visible = new PoiMarker("statue-1", "statue", UUID.randomUUID(), "Alex", worldId, "world",
                12.5, 70.0, -4.0, "golden", "King", Map.of("ru", "Король"), 100L);
        var ignored = new PoiMarker("statue-2", "statue", UUID.randomUUID(), "Alex", UUID.randomUUID(), "world_the_end",
                0, 64, 0, "default", "End", Map.of(), 101L);

        var rendered = renderer.render(List.of(visible, ignored));
        assertEquals(1, rendered.size());
        var layer = rendered.get(new WorldRef(worldId, "world")).get("poi.statue");
        assertNotNull(layer);
        assertEquals("poi", layer.descriptor().group());

        var point = layer.points().get("statue-1.poi-statue-golden.0");
        assertNotNull(point);
        assertEquals("control-map/poi/statue-gold.png", point.icon().path());
        assertEquals(32, point.icon().width());
        assertEquals("<strong>King</strong><br>Statue<br>Owner: Alex", point.detailHtml());
        assertTrue(point.multiLocaleHtml().contains("data-cm-locale=\"ru\" data-cm-label=\"Король\""));
        assertTrue(point.multiLocaleHtml().contains("Владелец: Alex"));
    }

    @Test
    void respectsDeletedDefaultTypesLocalizesActiveLocaleAndFallsBackLayerName() throws Exception {
        java.nio.file.Files.writeString(tempDir.resolve("poi-types.yaml"), """
                types:
                  shrine:
                    permission: controlmap.poi.type.shrine
                    default-name: Shrine
                    icons:
                      default:
                        path: control-map/poi/statue.png
                """);
        var ruLocalization = new LocalizationBundle() {
            @Override public String activeLocale() { return "ru"; }
            @Override public Set<String> availableLocales() { return Set.of("en", "ru"); }
            @Override public Optional<String> findText(String key) {
                return key.equals("poi.types.statue.name") ? Optional.of("Статуя") : Optional.empty();
            }
            @Override public String text(String key, String fallback) { return findText(key).orElse(fallback); }
            @Override public Map<String, String> translations(String key) { return Map.of(); }
            @Override public Map<String, String> section(String path) { return Map.of(); }
            @Override public Map<String, Map<String, String>> sectionTranslations(String path) { return Map.of(); }
        };

        PoiSettings custom = PoiSettings.load(tempDir, ruLocalization, Set.of());
        assertEquals(Set.of("shrine"), custom.types().keySet());
        assertEquals("Shrine", custom.types().get("shrine").layerName());

        Path freshDir = tempDir.resolve("fresh");
        PoiSettings defaults = PoiSettings.load(freshDir, ruLocalization, Set.of());
        assertEquals("Статуя", defaults.types().get("statue").defaultName());
    }
}
