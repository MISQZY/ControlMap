package org.misqzy.controlmap.source.poi;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.misqzy.controlmap.source.poi.config.PoiSettings;
import org.misqzy.controlmap.source.poi.config.PoiStorage;
import org.misqzy.controlmap.source.poi.config.SqlitePoiStorage;
import org.misqzy.controlmap.source.poi.model.PoiIcon;
import org.misqzy.controlmap.source.poi.model.PoiMarker;
import org.misqzy.controlmap.source.poi.model.PoiRegistry;
import org.misqzy.controlmap.source.poi.model.PoiType;

class PoiRegistryAndStorageTest {
    @TempDir
    Path tempDir;

    @Test
    void enforcesLimitsUpdatesMarkersAndPersistsToYaml() throws Exception {
        var statueType = new PoiType(
                "statue", "controlmap.poi.type.statue", Map.of(), Set.of(), Set.of(),
                "Statue", Map.of("ru", "Статуя"),
                Map.of(
                        "default", new PoiIcon("default", "control-map/poi/statue.png", 16, 32, 32, 32),
                        "golden", new PoiIcon("golden", "control-map/poi/statue-gold.png", 16, 32, 32, 32)
                ),
                "default", "Statues", Map.of("ru", "Статуи"), false, 50,
                0, 0, 1, "<strong>{name}</strong>", Map.of()
        );

        UUID owner = UUID.randomUUID();
        UUID world = UUID.randomUUID();
        var registry = new PoiRegistry();

        var first = registry.tryCreate(statueType, owner, "Alex", world, "world", 10, 64, 20, "Hero", "golden", false);
        assertTrue(first.isPresent());
        assertEquals("statue-1", first.get().id());
        assertEquals("golden", first.get().iconId());

        // Second marker hits maxPerPlayer = 1 unless bypassLimit = true.
        assertTrue(registry.tryCreate(statueType, owner, "Alex", world, "world", 15, 64, 25, null, null, false).isEmpty());
        assertTrue(registry.tryCreate(statueType, owner, "Alex", world, "world", 15, 64, 25, null, null, true).isPresent());

        registry.setLocale("statue-1", "ru", "Герой");
        registry.move("statue-1", world, "world", 100.5, 70.0, -50.25);

        var storage = new PoiStorage(tempDir);
        storage.save(registry.all());

        List<PoiMarker> reloaded = storage.load();
        assertEquals(2, reloaded.size());
        PoiMarker loadedFirst = reloaded.stream().filter(m -> m.id().equals("statue-1")).findFirst().orElseThrow();
        assertEquals("Hero", loadedFirst.customName());
        assertEquals("Герой", loadedFirst.locales().get("ru"));
        assertEquals(100.5, loadedFirst.x());
        assertEquals("golden", loadedFirst.iconId());
        assertFalse(registry.delete("statue-2").isEmpty());

        // Malformed entry in pois.yaml is skipped without crashing startup.
        java.nio.file.Files.writeString(tempDir.resolve("pois.yaml"), """
                pois:
                  bad-1:
                    type: statue
                    owner-uuid: not-a-uuid
                    world-uuid: also-bad
                  good-1:
                    type: statue
                    owner-uuid: %s
                    owner-name: Alex
                    world-uuid: %s
                    world-name: world
                    x: 1.0
                    y: 64.0
                    z: 2.0
                    icon: default
                """.formatted(owner, world));
        List<PoiMarker> resilient = storage.load();
        assertEquals(1, resilient.size());
        assertEquals("good-1", resilient.getFirst().id());

        // Deleting an older marker must never recycle its numeric ID.
        var freshRegistry = new PoiRegistry();
        freshRegistry.load(List.of(loadedFirst));
        assertTrue(freshRegistry.delete("statue-1").isPresent());
        PoiMarker next = freshRegistry.tryCreate(statueType, owner, "Alex", world, "world",
                20, 64, 30, "Next", "default", true).orElseThrow();
        assertEquals("statue-2", next.id());
    }

    @Test
    void persistsToSqliteAndAutoImportsExistingYaml() throws Exception {
        assertTrue(SqlitePoiStorage.isDriverAvailable());
        assertEquals("sqlite", PoiSettings.normalizeStorageBackend("SQLITE"));
        assertEquals("yaml", PoiSettings.normalizeStorageBackend("unknown"));

        UUID owner = UUID.randomUUID();
        UUID world = UUID.randomUUID();
        var marker1 = new PoiMarker(
                "statue-1", "statue", owner, "Alex", world, "world",
                12.5, 64.0, -30.25, "golden", "Hero Statue", "Built in 2026",
                Map.of("ru", "Статуя героя", "de", "Heldenstatue"), 1_700_000_000_000L
        );
        var marker2 = new PoiMarker(
                "landmark-1", "landmark", owner, "Alex", world, "world_nether",
                0.0, 128.0, 0.0, "default", null, null, Map.of(), 1_700_000_001_000L
        );

        // Seed legacy pois.yaml first and verify SqlitePoiStorage auto-imports it on first load.
        var yamlStorage = new PoiStorage(tempDir);
        yamlStorage.save(List.of(marker1, marker2));

        var sqlite = new SqlitePoiStorage(tempDir);
        List<PoiMarker> imported = sqlite.load();
        assertEquals(2, imported.size());
        PoiMarker loaded1 = imported.stream().filter(m -> m.id().equals("statue-1")).findFirst().orElseThrow();
        assertEquals("Hero Statue", loaded1.customName());
        assertEquals("Built in 2026", loaded1.description());
        assertEquals(Map.of("de", "Heldenstatue", "ru", "Статуя героя"), loaded1.locales());

        // Subsequent save replaces dataset cleanly (marker2 removed).
        sqlite.save(List.of(marker1));
        List<PoiMarker> afterUpdate = sqlite.load();
        assertEquals(1, afterUpdate.size());
        assertEquals("statue-1", afterUpdate.getFirst().id());
    }
}
