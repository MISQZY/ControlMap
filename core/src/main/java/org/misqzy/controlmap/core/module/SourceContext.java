package org.misqzy.controlmap.core.module;

import java.nio.file.Path;
import java.util.Set;

import org.misqzy.controlmap.core.ControlMapAPI;

public record SourceContext(ModuleEnvironment environment, Path moduleDirectory,
                            LocalizationBundle localization, Set<String> ignoredWorlds,
                            Runnable requestRefresh) {
    public SourceContext {
        ignoredWorlds = ignoredWorlds == null ? Set.of() : Set.copyOf(ignoredWorlds);
        requestRefresh = requestRefresh == null ? ControlMapAPI::requestRefresh : requestRefresh;
    }

    public SourceContext(ModuleEnvironment environment, Path moduleDirectory,
                         LocalizationBundle localization, Set<String> ignoredWorlds) {
        this(environment, moduleDirectory, localization, ignoredWorlds, ControlMapAPI::requestRefresh);
    }
}
