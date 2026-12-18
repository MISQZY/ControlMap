package org.misqzy.controlmap.plugin.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.logging.Logger;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LegacyConfigMigratorTest {
    @TempDir
    Path pluginsDir;

    @Test
    void migratesLegacyConfigLayersAndPoisAndRemainsIdempotent() throws Exception {
        Path legacyDir = pluginsDir.resolve(LegacyConfigMigrator.LEGACY_DIRECTORY_NAME);
        Path targetDir = pluginsDir.resolve("ControlMap");
        Files.createDirectories(legacyDir);

        Files.writeString(legacyDir.resolve("config.yml"), """
                locale: ru
                refresh-ticks: 40
                full-rescan-ticks: 600
                ignored-worlds:
                  - world_nether
                ignored-towns:
                  - SpawnTown
                min-town-blocks: 4
                min-residents: 2
                siegewar:
                  enabled: false
                town-name-replacements:
                  - from: "_"
                    to: " "
                """);
        Files.writeString(legacyDir.resolve("layers.yml"), "config-version: 1\n");
        Files.writeString(legacyDir.resolve("pois.yml"), "markers: []\n");

        var first = LegacyConfigMigrator.migrateIfNeeded(targetDir, Logger.getLogger("test"));
        assertTrue(first.migrated());
        assertEquals(List.of("config.yaml", "modules/towny/config.yaml",
                "modules/towny/layers.yaml", "modules/poi/pois.yaml"), first.migratedItems());
        assertTrue(Files.exists(targetDir.resolve(LegacyConfigMigrator.MARKER_FILE_NAME)));
        assertTrue(Files.exists(legacyDir.resolve("config.yml"))); // legacy untouched

        // CoreSettings.load syncs all missing defaults while keeping migrated user values!
        var core = CoreSettings.load(targetDir);
        assertEquals("ru", core.locale());
        assertEquals(40, core.refreshTicks());
        assertEquals(600, core.fullRescanTicks());
        assertTrue(core.ignoredWorlds().contains("world_nether"));

        var townyYaml = new YamlConfiguration();
        townyYaml.load(targetDir.resolve("modules/towny/config.yaml").toFile());
        assertEquals(List.of("SpawnTown"), townyYaml.getStringList("ignored-towns"));
        assertEquals(4, townyYaml.getInt("min-town-blocks"));
        assertEquals(2, townyYaml.getInt("min-residents"));
        assertFalse(townyYaml.getBoolean("siegewar.enabled", true));
        assertFalse(townyYaml.getMapList("town-names.replacements").isEmpty());

        // Second run is a clean no-op
        var second = LegacyConfigMigrator.migrateIfNeeded(targetDir, Logger.getLogger("test"));
        assertFalse(second.migrated());
    }

    @Test
    void skipsWhenControlMapAlreadyInitialized() throws Exception {
        Path legacyDir = pluginsDir.resolve(LegacyConfigMigrator.LEGACY_DIRECTORY_NAME);
        Path targetDir = pluginsDir.resolve("ControlMap");
        Files.createDirectories(legacyDir);
        Files.createDirectories(targetDir.resolve("modules/towny"));

        Files.writeString(legacyDir.resolve("config.yaml"), "locale: ru\nignored-towns: [Old]\n");
        Files.writeString(targetDir.resolve("config.yaml"), "locale: en\n");
        Files.writeString(targetDir.resolve("modules/towny/config.yaml"), "ignored-towns: [Current]\n");

        var result = LegacyConfigMigrator.migrateIfNeeded(targetDir, Logger.getLogger("test"));
        assertFalse(result.migrated());
        assertFalse(Files.exists(targetDir.resolve(LegacyConfigMigrator.MARKER_FILE_NAME)));

        var coreYaml = new YamlConfiguration();
        coreYaml.load(targetDir.resolve("config.yaml").toFile());
        assertEquals("en", coreYaml.getString("locale"));
    }

    @Test
    void handlesCorruptedLegacyConfigGracefully() throws Exception {
        Path legacyDir = pluginsDir.resolve(LegacyConfigMigrator.LEGACY_DIRECTORY_NAME);
        Path targetDir = pluginsDir.resolve("ControlMap");
        Files.createDirectories(legacyDir);
        Files.writeString(legacyDir.resolve("config.yml"), "locale: [unclosed");

        var result = LegacyConfigMigrator.migrateIfNeeded(targetDir, Logger.getLogger("test"));
        assertFalse(result.migrated());
        assertFalse(Files.exists(targetDir.resolve("config.yaml")));
    }
}
