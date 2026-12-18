package org.misqzy.controlmap.core.config;

import org.bukkit.configuration.file.YamlConfiguration;

/**
 * Single ordered schema migration step applied to a {@link YamlConfiguration} when upgrading
 * from {@link #fromVersion()} to {@link #toVersion()}.
 */
public interface YamlMigration {
    int fromVersion();

    int toVersion();

    String description();

    /**
     * Mutates {@code config} in place to upgrade it from {@link #fromVersion()} to {@link #toVersion()}.
     */
    void migrate(YamlConfiguration config);

    static YamlMigration of(int fromVersion, int toVersion, String description,
                            java.util.function.Consumer<YamlConfiguration> step) {
        if (toVersion <= fromVersion) {
            throw new IllegalArgumentException("toVersion must be greater than fromVersion");
        }
        return new YamlMigration() {
            @Override
            public int fromVersion() {
                return fromVersion;
            }

            @Override
            public int toVersion() {
                return toVersion;
            }

            @Override
            public String description() {
                return description;
            }

            @Override
            public void migrate(YamlConfiguration config) {
                step.accept(config);
            }
        };
    }
}
