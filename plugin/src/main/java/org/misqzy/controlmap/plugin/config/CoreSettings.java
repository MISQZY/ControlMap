package org.misqzy.controlmap.plugin.config;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;

import lombok.Builder;
import org.bukkit.configuration.InvalidConfigurationException;
import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.config.BackupManager;
import org.misqzy.controlmap.core.config.DatabaseSettings;
import org.misqzy.controlmap.core.module.LocalizationBundle;

@Builder(toBuilder = true)
public record CoreSettings(int refreshTicks, int fullRescanTicks, int snapshotEntriesPerTick,
                           int snapshotBudgetMillis, String locale, Set<String> ignoredWorlds,
                           Map<String, Boolean> enabledSources, Map<String, Boolean> enabledMaps,
                           boolean flectonePulseMessageDispatch,
                           boolean backupsEnabled, int maxBackups,
                           boolean updateCheckerEnabled,
                           DatabaseSettings database,
                           Map<CommandMessage, String> commandMessages,
                           LocalizationBundle localization) {
    public CoreSettings {
        ignoredWorlds = ignoredWorlds == null ? Set.of() : Set.copyOf(ignoredWorlds);
        enabledSources = enabledSources == null ? Map.of() : Map.copyOf(enabledSources);
        enabledMaps = enabledMaps == null ? Map.of() : Map.copyOf(enabledMaps);
        maxBackups = Math.max(0, maxBackups);
        database = database == null ? DatabaseSettings.YAML_DEFAULT : database;
        commandMessages = commandMessages == null ? Map.of() : Map.copyOf(commandMessages);
    }

    public CoreSettings(int refreshTicks, int fullRescanTicks, int snapshotEntriesPerTick,
                        int snapshotBudgetMillis, String locale, Set<String> ignoredWorlds,
                        Map<String, Boolean> enabledSources, Map<String, Boolean> enabledMaps,
                        boolean flectonePulseMessageDispatch,
                        boolean backupsEnabled, int maxBackups,
                        boolean updateCheckerEnabled,
                        Map<CommandMessage, String> commandMessages,
                        LocalizationBundle localization) {
        this(refreshTicks, fullRescanTicks, snapshotEntriesPerTick, snapshotBudgetMillis, locale,
                ignoredWorlds, enabledSources, enabledMaps, flectonePulseMessageDispatch,
                backupsEnabled, maxBackups, updateCheckerEnabled, DatabaseSettings.YAML_DEFAULT,
                commandMessages, localization);
    }

    public CoreSettings(int refreshTicks, int fullRescanTicks, int snapshotEntriesPerTick,
                        int snapshotBudgetMillis, String locale, Set<String> ignoredWorlds,
                        Map<String, Boolean> enabledSources, Map<String, Boolean> enabledMaps,
                        boolean flectonePulseMessageDispatch,
                        boolean backupsEnabled, int maxBackups,
                        Map<CommandMessage, String> commandMessages,
                        LocalizationBundle localization) {
        this(refreshTicks, fullRescanTicks, snapshotEntriesPerTick, snapshotBudgetMillis, locale,
                ignoredWorlds, enabledSources, enabledMaps, flectonePulseMessageDispatch,
                backupsEnabled, maxBackups, true, DatabaseSettings.YAML_DEFAULT, commandMessages, localization);
    }

    public CoreSettings(int refreshTicks, int fullRescanTicks, int snapshotEntriesPerTick,
                        int snapshotBudgetMillis, String locale, Set<String> ignoredWorlds,
                        Map<String, Boolean> enabledSources, Map<String, Boolean> enabledMaps,
                        boolean flectonePulseMessageDispatch,
                        Map<CommandMessage, String> commandMessages,
                        LocalizationBundle localization) {
        this(refreshTicks, fullRescanTicks, snapshotEntriesPerTick, snapshotBudgetMillis, locale,
                ignoredWorlds, enabledSources, enabledMaps, flectonePulseMessageDispatch,
                true, BackupManager.DEFAULT_MAX_BACKUPS, true, DatabaseSettings.YAML_DEFAULT,
                commandMessages, localization);
    }

    public static CoreSettings load(Path directory) throws IOException, InvalidConfigurationException {
        return CoreSettingsLoader.load(directory, null, null);
    }

    public static CoreSettings load(Path directory, @Nullable BackupManager backupManager,
                                    @Nullable Logger logger) throws IOException, InvalidConfigurationException {
        return CoreSettingsLoader.load(directory, backupManager, logger);
    }

    public boolean isSourceEnabled(String moduleId) {
        return enabledSources.getOrDefault(moduleId.toLowerCase(Locale.ROOT), true);
    }

    public boolean isMapEnabled(String moduleId) {
        return enabledMaps.getOrDefault(moduleId.toLowerCase(Locale.ROOT), true);
    }
}
