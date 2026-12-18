package org.misqzy.controlmap.core.config;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.logging.Logger;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.util.AtomicFiles;

/**
 * Unified comment-preserving, versioned YAML configuration loader and migrator.
 * <ul>
 *     <li>First-time creation copies the exact raw classpath resource bytes (preserving all comments and formatting).</li>
 *     <li>Existing files run ordered {@link YamlMigration} steps when {@code config-version} is outdated.</li>
 *     <li>Missing default keys can be soft-merged along with their comments without overwriting user values.</li>
 *     <li>Before any in-place modification, {@link BackupManager} archives the previous file; corrupted files are quarantined.</li>
 *     <li>Idempotent: already up-to-date files are neither rewritten nor backed up.</li>
 * </ul>
 */
public final class ManagedYamlConfig {
    public static final String VERSION_KEY = "config-version";

    private final Path file;
    private final Class<?> resourceOwner;
    private final String resourcePath;
    private final int currentVersion;
    private final boolean syncMissingDefaults;
    private final boolean attachDefaults;
    private final boolean warnUnknownTopLevelKeys;
    private final Set<String> skipDefaultSyncPrefixes;
    private final Set<String> preserveExistingSectionPrefixes;
    private final List<YamlMigration> migrations;
    private final @Nullable BackupManager backupManager;
    private final @Nullable Logger logger;

    private ManagedYamlConfig(Builder builder) {
        this.file = Objects.requireNonNull(builder.file, "file");
        this.resourceOwner = Objects.requireNonNull(builder.resourceOwner, "resourceOwner");
        this.resourcePath = Objects.requireNonNull(builder.resourcePath, "resourcePath");
        this.currentVersion = builder.currentVersion;
        this.syncMissingDefaults = builder.syncMissingDefaults;
        this.attachDefaults = builder.attachDefaults;
        this.warnUnknownTopLevelKeys = builder.warnUnknownTopLevelKeys;
        this.skipDefaultSyncPrefixes = Set.copyOf(builder.skipDefaultSyncPrefixes);
        this.preserveExistingSectionPrefixes = Set.copyOf(builder.preserveExistingSectionPrefixes);
        this.migrations = builder.migrations.stream()
                .sorted(Comparator.comparingInt(YamlMigration::fromVersion)
                        .thenComparingInt(YamlMigration::toVersion))
                .toList();
        this.backupManager = builder.backupManager;
        this.logger = builder.logger;
    }

    public static Builder builder(Path file, Class<?> resourceOwner, String resourcePath) {
        return new Builder(file, resourceOwner, resourcePath);
    }

    public LoadResult load() throws IOException, InvalidConfigurationException {
        byte[] rawDefaultBytes = readBundledBytes(resourceOwner, resourcePath);
        YamlConfiguration defaults = parseYaml(new String(rawDefaultBytes, StandardCharsets.UTF_8));

        if (Files.notExists(file)) {
            AtomicFiles.writeBytes(file, rawDefaultBytes, false);
            YamlConfiguration created = parseYaml(new String(rawDefaultBytes, StandardCharsets.UTF_8));
            if (attachDefaults) {
                created.setDefaults(defaults);
            }
            return new LoadResult(created, true, false, currentVersion, currentVersion, 0, null);
        }

        YamlConfiguration loaded = new YamlConfiguration();
        loaded.options().parseComments(true);
        try {
            loaded.load(file.toFile());
        } catch (InvalidConfigurationException exception) {
            if (backupManager != null) {
                Optional<Path> quarantined = backupManager.quarantineCorrupted(file, logger);
                if (quarantined.isPresent() && logger != null) {
                    logger.warning("Corrupted YAML in " + displayPath(file)
                            + "; saved a copy to " + backupManager.relativeDisplay(quarantined.get()));
                }
            }
            throw exception;
        }

        int fileVersion = loaded.contains(VERSION_KEY, true) ? loaded.getInt(VERSION_KEY, 0) : 0;
        boolean dirty = false;
        boolean versionMigrated = currentVersion > 0 && fileVersion < currentVersion;
        List<String> appliedDescriptions = new ArrayList<>();

        if (versionMigrated) {
            int activeVersion = Math.max(0, fileVersion);
            for (YamlMigration step : migrations) {
                if (step.fromVersion() == activeVersion && step.toVersion() <= currentVersion) {
                    step.migrate(loaded);
                    appliedDescriptions.add(step.description());
                    activeVersion = step.toVersion();
                    dirty = true;
                }
            }
            loaded.set(VERSION_KEY, currentVersion);
            copyCommentsIfMissing(loaded, defaults, VERSION_KEY);
            dirty = true;
        }

        int addedDefaults = 0;
        if (syncMissingDefaults) {
            addedDefaults = mergeMissingDefaults(loaded, defaults);
            if (addedDefaults > 0) {
                dirty = true;
            }
        }

        if (warnUnknownTopLevelKeys && logger != null) {
            warnUnknownKeys(loaded, defaults, logger);
        }

        Path backupPath = null;
        if (dirty) {
            ensureSectionComments(loaded, defaults);
            if (backupManager != null) {
                String reason = versionMigrated
                        ? "v" + fileVersion + "-to-v" + currentVersion
                        : "defaults-sync";
                backupPath = backupManager.backupFileBeforeMigration(file, reason, logger).orElse(null);
            }
            AtomicFiles.writeString(file, loaded.saveToString(), true);
            if (logger != null) {
                StringBuilder summary = new StringBuilder("Migrated ").append(displayPath(file));
                if (versionMigrated) {
                    summary.append(" (v").append(fileVersion).append(" -> v").append(currentVersion).append(")");
                }
                if (addedDefaults > 0) {
                    summary.append(" [added ").append(addedDefaults).append(" default key(s)]");
                }
                if (!appliedDescriptions.isEmpty()) {
                    summary.append(" [").append(String.join("; ", appliedDescriptions)).append("]");
                }
                if (backupPath != null && backupManager != null) {
                    summary.append("; backup saved to ").append(backupManager.relativeDisplay(backupPath));
                }
                logger.info(summary.toString());
            }
        }

        if (attachDefaults) {
            loaded.setDefaults(defaults);
        }
        return new LoadResult(loaded, false, dirty, fileVersion,
                currentVersion > 0 ? Math.max(fileVersion, currentVersion) : fileVersion,
                addedDefaults, backupPath);
    }

    private int mergeMissingDefaults(YamlConfiguration loaded, YamlConfiguration defaults) {
        int added = 0;
        for (var entry : defaults.getValues(true).entrySet()) {
            String key = entry.getKey();
            Object value = entry.getValue();
            if (value instanceof ConfigurationSection || key.equals(VERSION_KEY)) {
                continue;
            }
            if (matchesAnyPrefix(key, skipDefaultSyncPrefixes)) {
                continue;
            }
            if (isPreservedExistingSectionChild(loaded, key) || hasNonSectionAncestor(loaded, key)) {
                continue;
            }
            if (!loaded.contains(key, true)) {
                loaded.set(key, value);
                copyCommentsIfMissing(loaded, defaults, key);
                copyAncestorSectionCommentsIfMissing(loaded, defaults, key);
                added++;
            }
        }
        return added;
    }

    private static boolean hasNonSectionAncestor(YamlConfiguration loaded, String key) {
        int dot = key.indexOf('.');
        while (dot > 0) {
            String ancestor = key.substring(0, dot);
            if (loaded.contains(ancestor, true) && !loaded.isConfigurationSection(ancestor)) {
                return true;
            }
            dot = key.indexOf('.', dot + 1);
        }
        return false;
    }

    private boolean isPreservedExistingSectionChild(YamlConfiguration loaded, String key) {
        for (String prefix : preserveExistingSectionPrefixes) {
            if ((key.equals(prefix) || key.startsWith(prefix + ".")) && loaded.contains(prefix, true)) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesAnyPrefix(String key, Set<String> prefixes) {
        for (String prefix : prefixes) {
            if (key.equals(prefix) || key.startsWith(prefix + ".")) {
                return true;
            }
        }
        return false;
    }

    private void warnUnknownKeys(YamlConfiguration loaded, YamlConfiguration defaults, Logger targetLogger) {
        Set<String> knownTopLevel = defaults.getKeys(false);
        for (String key : loaded.getKeys(false)) {
            if (key.equals(VERSION_KEY) || knownTopLevel.contains(key)) {
                continue;
            }
            if (matchesAnyPrefix(key, skipDefaultSyncPrefixes) || matchesAnyPrefix(key, preserveExistingSectionPrefixes)) {
                continue;
            }
            targetLogger.warning("Unknown top-level key '" + key + "' in " + displayPath(file)
                    + " (check for typos or deprecated options)");
        }
    }

    private static void ensureSectionComments(YamlConfiguration loaded, YamlConfiguration defaults) {
        for (String key : defaults.getKeys(true)) {
            if (loaded.contains(key, true)) {
                copyCommentsIfMissing(loaded, defaults, key);
            }
        }
    }

    private static void copyAncestorSectionCommentsIfMissing(YamlConfiguration loaded,
                                                             YamlConfiguration defaults,
                                                             String key) {
        int dot = key.indexOf('.');
        while (dot > 0) {
            String ancestor = key.substring(0, dot);
            copyCommentsIfMissing(loaded, defaults, ancestor);
            dot = key.indexOf('.', dot + 1);
        }
    }

    private static void copyCommentsIfMissing(YamlConfiguration loaded, YamlConfiguration defaults, String key) {
        if (loaded.getComments(key).isEmpty()) {
            List<String> comments = defaults.getComments(key);
            if (!comments.isEmpty()) {
                loaded.setComments(key, comments);
            }
        }
        if (loaded.getInlineComments(key).isEmpty()) {
            List<String> inline = defaults.getInlineComments(key);
            if (!inline.isEmpty()) {
                loaded.setInlineComments(key, inline);
            }
        }
    }

    private String displayPath(Path path) {
        if (backupManager != null) {
            return backupManager.relativeDisplay(path);
        }
        return path.getFileName().toString();
    }

    private static YamlConfiguration parseYaml(String content) throws InvalidConfigurationException {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.options().parseComments(true);
        yaml.loadFromString(content);
        return yaml;
    }

    public static byte[] readBundledBytes(Class<?> owner, String resourcePath) throws IOException {
        String normalized = resourcePath.startsWith("/") ? resourcePath : "/" + resourcePath;
        try (InputStream resource = owner.getResourceAsStream(normalized)) {
            if (resource == null) {
                throw new IOException("Missing bundled resource " + resourcePath);
            }
            return resource.readAllBytes();
        }
    }

    public record LoadResult(YamlConfiguration config, boolean created, boolean migrated,
                             int previousVersion, int currentVersion, int addedDefaults,
                             @Nullable Path backupPath) {}

    public static final class Builder {
        private final Path file;
        private final Class<?> resourceOwner;
        private final String resourcePath;
        private int currentVersion = 1;
        private boolean syncMissingDefaults = true;
        private boolean attachDefaults = true;
        private boolean warnUnknownTopLevelKeys = true;
        private final Set<String> skipDefaultSyncPrefixes = new LinkedHashSet<>();
        private final Set<String> preserveExistingSectionPrefixes = new LinkedHashSet<>();
        private final List<YamlMigration> migrations = new ArrayList<>();
        private @Nullable BackupManager backupManager;
        private @Nullable Logger logger;

        private Builder(Path file, Class<?> resourceOwner, String resourcePath) {
            this.file = file;
            this.resourceOwner = resourceOwner;
            this.resourcePath = resourcePath;
        }

        public Builder currentVersion(int currentVersion) {
            this.currentVersion = Math.max(0, currentVersion);
            return this;
        }

        public Builder syncMissingDefaults(boolean syncMissingDefaults) {
            this.syncMissingDefaults = syncMissingDefaults;
            return this;
        }

        public Builder attachDefaults(boolean attachDefaults) {
            this.attachDefaults = attachDefaults;
            return this;
        }

        public Builder warnUnknownTopLevelKeys(boolean warnUnknownTopLevelKeys) {
            this.warnUnknownTopLevelKeys = warnUnknownTopLevelKeys;
            return this;
        }

        public Builder skipDefaultSyncPrefix(String prefix) {
            this.skipDefaultSyncPrefixes.add(prefix);
            return this;
        }

        public Builder preserveExistingSectionPrefix(String prefix) {
            this.preserveExistingSectionPrefixes.add(prefix);
            return this;
        }

        public Builder migration(YamlMigration migration) {
            this.migrations.add(Objects.requireNonNull(migration, "migration"));
            return this;
        }

        public Builder backupManager(@Nullable BackupManager backupManager) {
            this.backupManager = backupManager;
            return this;
        }

        public Builder logger(@Nullable Logger logger) {
            this.logger = logger;
            return this;
        }

        public ManagedYamlConfig build() {
            return new ManagedYamlConfig(this);
        }

        public LoadResult load() throws IOException, InvalidConfigurationException {
            return build().load();
        }
    }
}
