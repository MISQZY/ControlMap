package org.misqzy.controlmap.plugin.config;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.config.ManagedYamlConfig;
import org.misqzy.controlmap.core.util.AtomicFiles;

/**
 * Automatically migrates legacy {@code plugins/BlueMap-TownyControlMap} (0.2.0) configuration files
 * into {@code plugins/ControlMap} (1.0.0+) on first startup without modifying or deleting the legacy folder.
 */
public final class LegacyConfigMigrator {
    public static final String LEGACY_DIRECTORY_NAME = "BlueMap-TownyControlMap";
    public static final String MARKER_FILE_NAME = ".migrated-from-0.2.0";

    private static final List<String> CORE_KEYS = List.of(
            "locale",
            "refresh-ticks",
            "full-rescan-ticks",
            "snapshot-entries-per-tick",
            "snapshot-budget-millis",
            "ignored-worlds"
    );

    private static final List<String> TOWNY_KEYS = List.of(
            "ignored-towns",
            "min-town-blocks",
            "min-residents",
            "placeholderapi.enabled",
            "siegewar.enabled",
            "towny-war.enabled",
            "town-names.replacements",
            "nation-names.replacements"
    );

    private LegacyConfigMigrator() {
    }

    public record MigrationResult(boolean migrated, List<String> migratedItems) {
        public MigrationResult {
            migratedItems = migratedItems == null ? List.of() : List.copyOf(migratedItems);
        }

        public static MigrationResult skipped() {
            return new MigrationResult(false, List.of());
        }
    }

    public static MigrationResult migrateIfNeeded(Path controlMapDataDir, @Nullable Logger logger) {
        Objects.requireNonNull(controlMapDataDir, "controlMapDataDir");
        Path parent = controlMapDataDir.getParent();
        if (parent == null) {
            return MigrationResult.skipped();
        }
        return migrateIfNeeded(parent.resolve(LEGACY_DIRECTORY_NAME), controlMapDataDir, logger);
    }

    public static MigrationResult migrateIfNeeded(Path legacyDir, Path controlMapDataDir, @Nullable Logger logger) {
        Objects.requireNonNull(legacyDir, "legacyDir");
        Objects.requireNonNull(controlMapDataDir, "controlMapDataDir");

        Path marker = controlMapDataDir.resolve(MARKER_FILE_NAME);
        if (Files.exists(marker) || !Files.isDirectory(legacyDir)) {
            return MigrationResult.skipped();
        }

        Path legacyConfig = findFirstExisting(legacyDir, "config.yaml", "config.yml");
        Path legacyLayers = findFirstExisting(legacyDir, "layers.yaml", "layers.yml");
        Path legacyPoints = findFirstExisting(legacyDir, "points.yaml", "points.yml");
        Path legacyPois = findFirstExisting(legacyDir, "pois.yaml", "pois.yml");
        if (legacyConfig == null && legacyLayers == null && legacyPoints == null && legacyPois == null) {
            return MigrationResult.skipped();
        }

        Path targetCoreConfig = controlMapDataDir.resolve("config.yaml");
        Path targetTownyDir = controlMapDataDir.resolve("modules").resolve("towny");
        Path targetTownyConfig = targetTownyDir.resolve("config.yaml");

        // Do not interfere with an already-initialized ControlMap installation.
        if (Files.exists(targetCoreConfig) && Files.exists(targetTownyConfig)) {
            return MigrationResult.skipped();
        }

        List<String> migratedItems = new ArrayList<>();
        try {
            if (legacyConfig != null) {
                YamlConfiguration legacyYaml = loadYaml(legacyConfig);
                if (Files.notExists(targetCoreConfig) && writeSubsetYaml(legacyYaml, CORE_KEYS, targetCoreConfig)) {
                    migratedItems.add("config.yaml");
                }
                if (Files.notExists(targetTownyConfig) && writeTownyYaml(legacyYaml, targetTownyConfig)) {
                    migratedItems.add("modules/towny/config.yaml");
                }
            }
            if (copyIfAbsent(legacyLayers, targetTownyDir.resolve("layers.yaml"))) {
                migratedItems.add("modules/towny/layers.yaml");
            }
            if (copyIfAbsent(legacyPoints, targetTownyDir.resolve("points.yaml"))) {
                migratedItems.add("modules/towny/points.yaml");
            }
            if (copyIfAbsent(legacyPois, controlMapDataDir.resolve("modules").resolve("poi").resolve("pois.yaml"))) {
                migratedItems.add("modules/poi/pois.yaml");
            }

            if (migratedItems.isEmpty()) {
                return MigrationResult.skipped();
            }

            String markerBody = "Migrated from " + legacyDir.getFileName() + " at " + Instant.now()
                    + System.lineSeparator() + "Files: " + String.join(", ", migratedItems) + System.lineSeparator();
            AtomicFiles.writeString(marker, markerBody, false);

            if (logger != null) {
                logger.info("Migrated legacy BlueMap-TownyControlMap (0.2.0) configuration into ControlMap: "
                        + String.join(", ", migratedItems)
                        + ". The legacy folder was left untouched and can be archived or removed once verified.");
            }
            return new MigrationResult(true, migratedItems);
        } catch (IOException | InvalidConfigurationException exception) {
            if (logger != null) {
                logger.log(Level.WARNING,
                        "Could not migrate legacy BlueMap-TownyControlMap configuration from " + legacyDir
                                + "; continuing with ControlMap defaults",
                        exception);
            }
            return MigrationResult.skipped();
        }
    }

    private static @Nullable Path findFirstExisting(Path dir, String... fileNames) {
        for (String name : fileNames) {
            Path candidate = dir.resolve(name);
            if (Files.isRegularFile(candidate)) {
                return candidate;
            }
        }
        return null;
    }

    private static YamlConfiguration loadYaml(Path path) throws IOException, InvalidConfigurationException {
        var yaml = new YamlConfiguration();
        yaml.load(path.toFile());
        return yaml;
    }

    private static boolean writeSubsetYaml(YamlConfiguration source, List<String> keys, Path target)
            throws IOException {
        var out = new YamlConfiguration();
        int copied = 0;
        for (String key : keys) {
            if (source.contains(key, true)) {
                out.set(key, source.get(key));
                copied++;
            }
        }
        if (copied == 0) {
            return false;
        }
        out.set(ManagedYamlConfig.VERSION_KEY, 1);
        AtomicFiles.writeString(target, out.saveToString(), false);
        return true;
    }

    private static boolean writeTownyYaml(YamlConfiguration source, Path target) throws IOException {
        var out = new YamlConfiguration();
        int copied = 0;
        for (String key : TOWNY_KEYS) {
            if (source.contains(key, true)) {
                out.set(key, source.get(key));
                copied++;
            }
        }
        if (!out.contains("town-names.replacements", true) && source.contains("town-name-replacements", true)) {
            out.set("town-names.replacements", source.get("town-name-replacements"));
            copied++;
        }
        if (!out.contains("nation-names.replacements", true) && source.contains("nation-name-replacements", true)) {
            out.set("nation-names.replacements", source.get("nation-name-replacements"));
            copied++;
        }
        if (copied == 0) {
            return false;
        }
        out.set(ManagedYamlConfig.VERSION_KEY, 1);
        AtomicFiles.writeString(target, out.saveToString(), false);
        return true;
    }

    private static boolean copyIfAbsent(@Nullable Path source, Path target) throws IOException {
        if (source == null || Files.exists(target)) {
            return false;
        }
        byte[] bytes = Files.readAllBytes(source);
        AtomicFiles.writeBytes(target, bytes, false);
        return true;
    }
}
