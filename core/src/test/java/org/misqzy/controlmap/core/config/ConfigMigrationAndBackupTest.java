package org.misqzy.controlmap.core.config;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.logging.Logger;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConfigMigrationAndBackupTest {
    private static final Logger LOGGER = Logger.getLogger("ControlMapTest");

    @Test
    void freshInstallExtractsExactTemplateAndUpgradeBackupsAreIdempotentAndRotated(@TempDir Path dataDir) throws Exception {
        BackupManager backups = new BackupManager(dataDir, true, 2);

        // Fresh empty directory should not create a useless upgrade backup.
        assertTrue(backups.backupUpgradeIfNeeded("1.0.0", LOGGER).isEmpty());
        assertTrue(backups.listBackups().isEmpty());

        // First config load copies exact raw bytes including comments.
        Path cfg = dataDir.resolve("config.yaml");
        var created = ManagedYamlConfig.builder(cfg, ConfigMigrationAndBackupTest.class, "test-config.yaml")
                .currentVersion(2)
                .backupManager(backups)
                .logger(LOGGER)
                .load();
        assertTrue(created.created());
        assertFalse(created.migrated());
        String rawOnDisk = Files.readString(cfg, StandardCharsets.UTF_8);
        assertTrue(rawOnDisk.contains("# Main refresh interval."));
        assertTrue(rawOnDisk.contains("config-version: 2"));

        // Same version restart creates no upgrade backup.
        assertTrue(backups.backupUpgradeIfNeeded("1.0.0", LOGGER).isEmpty());
        assertTrue(backups.listBackups().isEmpty());

        // Version upgrade creates a full snapshot.
        Optional<BackupManager.BackupSummary> up1 = backups.backupUpgradeIfNeeded("1.1.0", LOGGER);
        assertTrue(up1.isPresent());
        assertEquals(1, up1.get().fileCount());
        assertTrue(up1.get().name().startsWith("upgrade-1.0.0-to-1.1.0_"));

        // Two more manual backups -> rotation keeps maxBackups = 2.
        backups.createFullBackup("manual-a", LOGGER);
        backups.createFullBackup("manual-b", LOGGER);
        assertEquals(2, backups.listBackups().size());
    }

    @Test
    void migratesLegacyConfigWithOrderedStepsPreservesUserSectionsAndIsIdempotent(@TempDir Path dataDir) throws Exception {
        BackupManager backups = new BackupManager(dataDir, true, 10);
        Path cfg = dataDir.resolve("config.yaml");

        // Legacy v0 config: uses old key 'old-refresh', deletes 'custom.example', customizes 'levels.metropolis'.
        Files.writeString(cfg, """
                old-refresh: 250
                features:
                  alpha: false
                custom: {}
                levels:
                  metropolis:
                    icon: metro.png
                """, StandardCharsets.UTF_8);

        YamlMigration v0ToV1 = YamlMigration.of(0, 1, "rename old-refresh -> refresh-ticks", yaml -> {
            if (yaml.contains("old-refresh", true)) {
                yaml.set("refresh-ticks", yaml.get("old-refresh"));
                yaml.set("old-refresh", null);
            }
        });
        YamlMigration v1ToV2 = YamlMigration.of(1, 2, "ensure refresh-ticks >= 10", yaml -> {
            if (yaml.getInt("refresh-ticks", 100) < 10) {
                yaml.set("refresh-ticks", 10);
            }
        });

        var first = ManagedYamlConfig.builder(cfg, ConfigMigrationAndBackupTest.class, "test-config.yaml")
                .currentVersion(2)
                .syncMissingDefaults(true)
                .skipDefaultSyncPrefix("custom")
                .preserveExistingSectionPrefix("levels")
                .migration(v0ToV1)
                .migration(v1ToV2)
                .backupManager(backups)
                .logger(LOGGER)
                .load();

        assertFalse(first.created());
        assertTrue(first.migrated());
        assertEquals(0, first.previousVersion());
        assertEquals(2, first.currentVersion());
        assertNotNull(first.backupPath());
        assertTrue(Files.isRegularFile(first.backupPath()));

        YamlConfiguration migrated = first.config();
        assertEquals(2, migrated.getInt("config-version"));
        assertEquals(250, migrated.getInt("refresh-ticks"));
        assertFalse(migrated.contains("old-refresh", true));
        assertFalse(migrated.getBoolean("features.alpha")); // user override kept
        assertFalse(migrated.getBoolean("features.beta"));  // new default synced
        assertTrue(migrated.contains("features.beta", true));
        assertFalse(migrated.contains("custom.example", true)); // skipped user section
        assertTrue(migrated.contains("levels.metropolis.icon", true));
        assertFalse(migrated.contains("levels.village.icon", true)); // preserved existing section

        // Verify comments from defaults were copied onto synced keys.
        String savedText = Files.readString(cfg, StandardCharsets.UTF_8);
        assertTrue(savedText.contains("Enable beta feature."));

        // Second load must be completely idempotent (no rewrite, no extra backup).
        var second = ManagedYamlConfig.builder(cfg, ConfigMigrationAndBackupTest.class, "test-config.yaml")
                .currentVersion(2)
                .syncMissingDefaults(true)
                .skipDefaultSyncPrefix("custom")
                .preserveExistingSectionPrefix("levels")
                .migration(v0ToV1)
                .migration(v1ToV2)
                .backupManager(backups)
                .logger(LOGGER)
                .load();

        assertFalse(second.migrated());
        assertEquals(0, second.addedDefaults());
        assertNull(second.backupPath());
    }

    @Test
    void quarantinesCorruptedYamlAndRecoversDataFileFromRollingBackup(@TempDir Path dataDir) throws Exception {
        BackupManager backups = new BackupManager(dataDir, true, 10);

        // Corrupted config is quarantined before throwing.
        Path brokenCfg = dataDir.resolve("config.yaml");
        Files.writeString(brokenCfg, "refresh-ticks: [unclosed\n", StandardCharsets.UTF_8);
        assertThrows(InvalidConfigurationException.class, () -> ManagedYamlConfig.builder(
                        brokenCfg, ConfigMigrationAndBackupTest.class, "test-config.yaml")
                .currentVersion(2)
                .backupManager(backups)
                .logger(LOGGER)
                .load());
        Path corruptedDir = dataDir.resolve("backups").resolve("corrupted");
        assertTrue(Files.isDirectory(corruptedDir));

        // SafeDataFile saves rolling .bak and recovers automatically when primary file gets corrupted.
        SafeDataFile safeFile = new SafeDataFile(dataDir.resolve("modules/poi/pois.yaml"), backups, LOGGER);
        safeFile.saveAtomically("schema-version: 1\npois:\n  p1:\n    name: First\n");
        safeFile.saveAtomically("schema-version: 1\npois:\n  p1:\n    name: Second\n");
        assertTrue(Files.isRegularFile(safeFile.backupFile()));

        // Corrupt primary file.
        Files.writeString(safeFile.file(), "pois: [broken: yaml: {{{", StandardCharsets.UTF_8);

        var outcome = safeFile.loadWithRecovery(source -> {
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.load(source.toFile());
            return List.of(yaml.getString("pois.p1.name", ""));
        }, List.of());

        assertTrue(outcome.recoveredFromBackup());
        assertEquals(List.of("First"), outcome.data());
        // Primary file was also restored from .bak.
        assertTrue(Files.readString(safeFile.file(), StandardCharsets.UTF_8).contains("First"));

        // Missing primary file recovers from .bak and restores primary on disk.
        Files.delete(safeFile.file());
        var missingOutcome = safeFile.loadWithRecovery(source -> {
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.load(source.toFile());
            return List.of(yaml.getString("pois.p1.name", ""));
        }, List.of());
        assertTrue(missingOutcome.recoveredFromBackup());
        assertEquals(List.of("First"), missingOutcome.data());
        assertTrue(Files.isRegularFile(safeFile.file()));

        // RuntimeException in reader is rethrown without quarantining the primary file.
        assertThrows(IllegalStateException.class, () -> safeFile.loadWithRecovery(source -> {
            throw new IllegalStateException("bug in reader");
        }, List.of()));
    }

    @Test
    void skipsNonContiguousMigrationStepsAndHandlesDowngradedVersionWithoutFalseMigration(@TempDir Path dataDir) throws Exception {
        BackupManager backups = new BackupManager(dataDir, true, 10);
        Path cfg = dataDir.resolve("config.yaml");
        Files.writeString(cfg, "config-version: 1\nrefresh-ticks: 100\n", StandardCharsets.UTF_8);

        boolean[] skippedStepRan = {false};
        YamlMigration v2ToV3 = YamlMigration.of(2, 3, "should not run on v1 without 1->2",
                yaml -> skippedStepRan[0] = true);
        var res = ManagedYamlConfig.builder(cfg, ConfigMigrationAndBackupTest.class, "test-config.yaml")
                .currentVersion(3)
                .migration(v2ToV3)
                .backupManager(backups)
                .logger(LOGGER)
                .load();
        assertFalse(skippedStepRan[0]);
        assertEquals(3, res.config().getInt("config-version"));

        // Newer config on older plugin version preserves config-version and does not log v3 -> v2 migration.
        Files.writeString(cfg, "config-version: 5\nrefresh-ticks: 100\n", StandardCharsets.UTF_8);
        var downgrade = ManagedYamlConfig.builder(cfg, ConfigMigrationAndBackupTest.class, "test-config.yaml")
                .currentVersion(2)
                .backupManager(backups)
                .logger(LOGGER)
                .load();
        assertEquals(5, downgrade.config().getInt("config-version"));
        assertTrue(downgrade.backupPath() == null || downgrade.backupPath().toString().contains("defaults-sync"));
    }
}
