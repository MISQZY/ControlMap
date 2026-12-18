package org.misqzy.controlmap.plugin.config;

import lombok.experimental.UtilityClass;
import org.bukkit.configuration.ConfigurationSection;

@UtilityClass
final class CoreYamlReader {
    static int integer(ConfigurationSection config, String path, int minimum) {
        if (config.get(path) instanceof Integer value && value >= minimum) {
            return value;
        }
        throw invalid(path, "an integer >= " + minimum);
    }

    static boolean bool(ConfigurationSection config, String path) {
        if (config.get(path) instanceof Boolean value) {
            return value;
        }
        throw invalid(path, "a boolean");
    }

    static String string(ConfigurationSection config, String path) {
        if (config.get(path) instanceof String value) {
            return value;
        }
        throw invalid(path, "a string");
    }

    static IllegalArgumentException invalid(String path, String expected) {
        return new IllegalArgumentException(path + " must be " + expected);
    }
}
