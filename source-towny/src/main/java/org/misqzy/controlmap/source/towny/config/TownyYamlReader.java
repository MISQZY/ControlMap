package org.misqzy.controlmap.source.towny.config;

import java.math.BigDecimal;
import java.math.RoundingMode;

import lombok.experimental.UtilityClass;
import org.bukkit.configuration.ConfigurationSection;

@UtilityClass
final class TownyYamlReader {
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

    static float finiteFloat(ConfigurationSection config, String path) {
        if (config.get(path) instanceof Number number && Float.isFinite(number.floatValue())) {
            return round(number.doubleValue());
        }
        throw invalid(path, "a finite number");
    }

    static float round(double value) {
        return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP).floatValue();
    }

    static IllegalArgumentException invalid(String path, String expected) {
        return new IllegalArgumentException(path + " must be " + expected);
    }
}
