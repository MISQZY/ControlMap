package org.misqzy.controlmap.source.towny.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.misqzy.controlmap.core.module.LocalizationBundle;
import org.misqzy.controlmap.source.towny.model.TownyLayer;
import org.misqzy.controlmap.source.towny.model.TownySnapshot.SpawnType;

class TownySettingsTest {
    @TempDir
    Path directory;

    private static final LocalizationBundle STUB_LOCALIZATION = new LocalizationBundle() {
        @Override public String activeLocale() { return "en"; }
        @Override public Optional<String> findText(String key) { return Optional.of(key); }
        @Override public String text(String key, String fallback) { return key; }
        @Override public Map<String, String> translations(String key) { return Map.of("en", key); }
        @Override public Map<String, String> section(String path) { return Map.of("bank", "Bank"); }
        @Override public Map<String, Map<String, String>> sectionTranslations(String path) {
            return Map.of("en", Map.of("bank", "Bank"), "ru", Map.of("bank", "Банк"));
        }
    };

    @Test
    void loadsDefaultsAndParsesTownLevelIcons() throws Exception {
        Files.writeString(directory.resolve("layers.yaml"), """
                basic:
                  towns:
                    points:
                      town-spawn:
                        icon: control-map/town-spawn.png
                        anchor-x: 16
                        anchor-y: 29
                      town-levels:
                        settlement:
                          icon: control-map/settlement.png
                          anchor-x: 12
                          anchor-y: 24
                          width: 24
                          height: 24
                        Large City:
                          icon: control-map/large-city.png
                          label: 'Metropolis · {town}'
                        '5':
                          icon: control-map/tier5.png
                        village:
                          icon: ''
                """);

        TownySettings settings = TownySettings.load(directory, STUB_LOCALIZATION);
        assertEquals(40, settings.residentListLimit());
        assertEquals("control-map/town-spawn.png", settings.spawnPoints().get(SpawnType.TOWN).icon());
        assertEquals("control-map/settlement.png", settings.townLevelPoints().get("settlement").icon());
        assertEquals(24, settings.townLevelPoints().get("settlement").width());
        assertEquals("control-map/large-city.png", settings.townLevelPoints().get("large-city").icon());
        assertEquals("Metropolis · {town}", settings.townLevelPoints().get("large-city").label());
        assertEquals("control-map/tier5.png", settings.townLevelPoints().get("5").icon());
        assertFalse(settings.townLevelPoints().containsKey("village"));
        assertTrue(settings.layers().containsKey(TownyLayer.TOWNS));
        assertTrue(settings.layers().containsKey(TownyLayer.NATIONS));
    }

    @Test
    void rejectsExternalIconUrlsInTownLevels() throws Exception {
        Files.writeString(directory.resolve("layers.yaml"), """
                basic:
                  towns:
                    points:
                      town-levels:
                        city:
                          icon: https://example.com/city.png
                """);

        assertThrows(IllegalArgumentException.class, () -> TownySettings.load(directory, STUB_LOCALIZATION));
    }

    @Test
    void loadsConfigFiltersAndNameReplacements() throws Exception {
        Files.writeString(directory.resolve("config.yaml"), """
                ignored-towns:
                  - Admin_Town
                min-town-blocks: 4
                min-residents: 2
                town-names:
                  replacements:
                    - from: "_"
                      to: " "
                """);

        TownySettings settings = TownySettings.load(directory, STUB_LOCALIZATION);
        assertEquals(Set.of("admin_town"), settings.ignoredTowns());
        assertEquals(4, settings.minTownBlocks());
        assertEquals(2, settings.minResidents());
        assertEquals("New York", settings.formatTownName("New_York"));
    }

    @Test
    void doesNotResurrectDeletedDefaultCustomLayersAndUsesTownTemplateForAtWar() throws Exception {
        Files.writeString(directory.resolve("layers.yaml"), """
                custom:
                  at-war:
                    source: at-war
                    description:
                      name: layers.at-war.name
                """);
        var localization = new LocalizationBundle() {
            @Override public String activeLocale() { return "en"; }
            @Override public Optional<String> findText(String key) {
                return switch (key) {
                    case "layers.towns.marker-label" -> Optional.of("{town}");
                    case "layers.towns.popup" -> Optional.of("<b>{town}</b>");
                    case "layers.at-war.name" -> Optional.of("At war");
                    case "layers.target-plots.marker-label" -> Optional.of("{type} · {town}");
                    case "layers.target-plots.popup" -> Optional.of("<b>{type}</b><br>{town}");
                    default -> Optional.empty();
                };
            }
            @Override public String text(String key, String fallback) { return findText(key).orElse(fallback); }
            @Override public Map<String, String> translations(String key) { return Map.of("en", findText(key).orElse(key)); }
            @Override public Map<String, String> section(String path) { return Map.of(); }
            @Override public Map<String, Map<String, String>> sectionTranslations(String path) { return Map.of(); }
        };

        TownySettings settings = TownySettings.load(directory, localization);
        assertTrue(settings.layers().keySet().stream().noneMatch(l -> l.key().equals("shops")));
        assertTrue(settings.layers().keySet().stream().noneMatch(l -> l.key().equals("arenas")));
        var atWarLayer = settings.layers().keySet().stream()
                .filter(l -> l.key().equals("at-war")).findFirst().orElseThrow();
        assertEquals("{town}", settings.layers().get(atWarLayer).label());
    }
}
