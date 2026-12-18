package org.misqzy.controlmap.core.module;

import java.nio.file.Path;

public record MapPlatformContext(ModuleEnvironment environment, Path moduleDirectory,
                                 LocalizationBundle localization, Runnable requestRepublish) {}
