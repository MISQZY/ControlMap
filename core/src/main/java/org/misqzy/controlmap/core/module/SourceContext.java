package org.misqzy.controlmap.core.module;

import java.nio.file.Path;
import java.util.Set;

import org.misqzy.controlmap.core.ControlMapAPI;
import org.misqzy.controlmap.core.config.DatabaseSettings;

public record SourceContext(ModuleEnvironment environment, Path moduleDirectory,
                            LocalizationBundle localization, Set<String> ignoredWorlds,
                            Runnable requestRefresh, DatabaseSettings database) {
    public SourceContext {
        ignoredWorlds = ignoredWorlds == null ? Set.of() : Set.copyOf(ignoredWorlds);
        requestRefresh = requestRefresh == null ? ControlMapAPI::requestRefresh : requestRefresh;
        database = database == null ? DatabaseSettings.YAML_DEFAULT : database;
    }

    public SourceContext(ModuleEnvironment environment, Path moduleDirectory,
                         LocalizationBundle localization, Set<String> ignoredWorlds,
                         Runnable requestRefresh) {
        this(environment, moduleDirectory, localization, ignoredWorlds, requestRefresh, DatabaseSettings.YAML_DEFAULT);
    }

    public SourceContext(ModuleEnvironment environment, Path moduleDirectory,
                         LocalizationBundle localization, Set<String> ignoredWorlds) {
        this(environment, moduleDirectory, localization, ignoredWorlds, ControlMapAPI::requestRefresh,
                DatabaseSettings.YAML_DEFAULT);
    }
}
