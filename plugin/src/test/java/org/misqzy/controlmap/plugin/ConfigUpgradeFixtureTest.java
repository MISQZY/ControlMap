package org.misqzy.controlmap.plugin;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.logging.Logger;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.misqzy.controlmap.core.config.BackupManager;
import org.misqzy.controlmap.plugin.config.CommandMessage;
import org.misqzy.controlmap.plugin.config.CoreSettings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConfigUpgradeFixtureTest {
    private static final Logger LOGGER = Logger.getLogger("ControlMapUpgradeTest");

    @Test
    void upgradesLegacy100FolderCreatesSnapshotAndMergesMissingKeys(@TempDir Path dataDir) throws Exception {
        // Simulate a legacy 1.0.0 server folder without config-version, backups section, or backup command messages.
        Files.writeString(dataDir.resolve("config.yaml"), """
                refresh-ticks: 200
                full-rescan-ticks: 2400
                snapshot-entries-per-tick: 256
                snapshot-budget-millis: 3
                locale: ru
                ignored-worlds:
                  - world_nether
                modules:
                  sources:
                    towny:
                      enabled: true
                    poi:
                      enabled: false
                  maps:
                    bluemap:
                      enabled: true
                """, StandardCharsets.UTF_8);
        Files.createDirectories(dataDir.resolve("localization"));
        Files.writeString(dataDir.resolve("localization/messages_ru.yaml"), """
                commands:
                  reload-success: 'Кастомное сообщение перезагрузки'
                """, StandardCharsets.UTF_8);

        BackupManager backups = new BackupManager(dataDir);
        var upgradeBackup = backups.backupUpgradeIfNeeded("1.0.0", LOGGER);
        assertTrue(upgradeBackup.isPresent());
        assertTrue(upgradeBackup.get().name().startsWith("upgrade-legacy-to-1.0.0_"));
        assertEquals(2, upgradeBackup.get().fileCount());

        CoreSettings settings = CoreSettings.load(dataDir, backups, LOGGER);
        assertEquals(200, settings.refreshTicks());
        assertEquals("ru", settings.locale());
        assertFalse(settings.isSourceEnabled("poi"));
        assertTrue(settings.backupsEnabled());
        assertEquals(10, settings.maxBackups());
        // Custom translation preserved while newly added backup message keys were merged onto disk.
        assertEquals("Кастомное сообщение перезагрузки", settings.commandMessages().get(CommandMessage.RELOAD_SUCCESS));
        assertTrue(settings.commandMessages().get(CommandMessage.BACKUP_SUCCESS).contains("{path}"));

        // Verify disk files now carry config-version: 1 and merged defaults.
        YamlConfiguration onDiskConfig = YamlConfiguration.loadConfiguration(dataDir.resolve("config.yaml").toFile());
        assertEquals(1, onDiskConfig.getInt("config-version"));
        assertTrue(onDiskConfig.contains("backups.enabled", true));
        assertTrue(onDiskConfig.contains("modules.sources.skyblock.enabled", true));

        YamlConfiguration onDiskRu = YamlConfiguration.loadConfiguration(
                dataDir.resolve("localization/messages_ru.yaml").toFile());
        assertEquals(1, onDiskRu.getInt("config-version"));
        assertEquals("Кастомное сообщение перезагрузки", onDiskRu.getString("commands.reload-success"));
        assertTrue(onDiskRu.contains("commands.backup-success", true));

        // Second boot on same version produces no new upgrade backup and no new migration backup.
        int migrationsBefore = countDirectories(dataDir.resolve("backups/migrations"));
        assertTrue(backups.backupUpgradeIfNeeded("1.0.0", LOGGER).isEmpty());
        CoreSettings.load(dataDir, backups, LOGGER);
        assertEquals(migrationsBefore, countDirectories(dataDir.resolve("backups/migrations")));
    }

    private static int countDirectories(Path dir) throws Exception {
        if (!Files.isDirectory(dir)) {
            return 0;
        }
        try (var stream = Files.list(dir)) {
            return (int) stream.filter(Files::isDirectory).count();
        }
    }
}
