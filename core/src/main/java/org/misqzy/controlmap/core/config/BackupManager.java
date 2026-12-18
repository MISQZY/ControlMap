package org.misqzy.controlmap.core.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.util.AtomicFiles;

/**
 * Manages automatic and manual configuration/data backups, upgrade snapshots,
 * corrupted file quarantine, and count-based backup retention under {@code <dataDir>/backups}.
 */
public final class BackupManager {
    public static final int DEFAULT_MAX_BACKUPS = 10;

    private static final String BACKUPS_DIR = "backups";
    private static final String MIGRATIONS_DIR = "migrations";
    private static final String CORRUPTED_DIR = "corrupted";
    private static final String STATE_DIR = ".state";
    private static final String VERSION_FILE = "version.txt";
    private static final DateTimeFormatter TIMESTAMP_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT);
    private static final Pattern TIMESTAMP_PATTERN = Pattern.compile("(\\d{8}-\\d{6})(?:-(\\d+))?");

    private final Path dataDirectory;
    private final Path backupsDirectory;
    private final Object backupLock = new Object();
    private volatile boolean enabled;
    private volatile int maxBackups;

    public BackupManager(Path dataDirectory) {
        this(dataDirectory, true, DEFAULT_MAX_BACKUPS);
    }

    public BackupManager(Path dataDirectory, boolean enabled, int maxBackups) {
        this.dataDirectory = dataDirectory.toAbsolutePath().normalize();
        this.backupsDirectory = this.dataDirectory.resolve(BACKUPS_DIR);
        this.enabled = enabled;
        this.maxBackups = Math.max(0, maxBackups);
    }

    public Path dataDirectory() {
        return dataDirectory;
    }

    public Path backupsDirectory() {
        return backupsDirectory;
    }

    public boolean enabled() {
        return enabled;
    }

    public int maxBackups() {
        return maxBackups;
    }

    public void configure(boolean enabled, int maxBackups) {
        this.enabled = enabled;
        this.maxBackups = Math.max(0, maxBackups);
    }

    /**
     * Checks the persisted plugin version marker against {@code currentPluginVersion}.
     * When existing configuration/data files are present and the version changed (or no marker existed yet),
     * captures a full pre-upgrade snapshot before any config migrations run, then updates the marker.
     */
    public Optional<BackupSummary> backupUpgradeIfNeeded(String currentPluginVersion, @Nullable Logger logger) {
        String normalizedCurrent = sanitizeVersion(currentPluginVersion);
        Path versionFile = dataDirectory.resolve(STATE_DIR).resolve(VERSION_FILE);
        String previousVersion = readStoredVersion(versionFile);

        Optional<BackupSummary> result = Optional.empty();
        boolean hasExistingData = Files.exists(dataDirectory.resolve("config.yaml"))
                || Files.isDirectory(dataDirectory.resolve("modules"));
        boolean backupFailed = false;

        if (enabled && hasExistingData && !normalizedCurrent.equals(previousVersion)) {
            String fromLabel = previousVersion == null || previousVersion.isBlank() ? "legacy" : previousVersion;
            String label = "upgrade-" + fromLabel + "-to-" + normalizedCurrent;
            try {
                BackupSummary summary = createFullBackup(label, logger);
                if (summary.fileCount() > 0) {
                    result = Optional.of(summary);
                    if (logger != null) {
                        logger.info("Created pre-upgrade backup (" + summary.fileCount() + " files) at "
                                + relativeDisplay(summary.directory()));
                    }
                }
            } catch (IOException exception) {
                backupFailed = true;
                if (logger != null) {
                    logger.log(Level.WARNING, "Could not create pre-upgrade ControlMap backup", exception);
                }
            }
        }

        if (!backupFailed) {
            try {
                AtomicFiles.writeString(versionFile, normalizedCurrent + "\n", true);
            } catch (IOException exception) {
                if (logger != null) {
                    logger.log(Level.FINE, "Could not update ControlMap version state marker", exception);
                }
            }
        }
        return result;
    }

    /**
     * Creates a full snapshot of all configuration, localization, and persistent data files
     * in {@link #dataDirectory()} (excluding {@code backups/}, {@code .state/}, and {@code *.tmp}).
     */
    public BackupSummary createFullBackup(String label, @Nullable Logger logger) throws IOException {
        synchronized (backupLock) {
            Files.createDirectories(backupsDirectory);
            Path targetDir = uniqueDirectory(backupsDirectory, sanitizeLabel(label) + "_" + timestamp());
            Files.createDirectories(targetDir);

            int[] count = {0};
            long[] bytes = {0L};
            if (Files.isDirectory(dataDirectory)) {
                Files.walkFileTree(dataDirectory, new SimpleFileVisitor<>() {
                    @Override
                    public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                        Path rel = dataDirectory.relativize(dir);
                        if (rel.getNameCount() > 0) {
                            String top = rel.getName(0).toString();
                            if (top.equals(BACKUPS_DIR) || top.equals(STATE_DIR)) {
                                return FileVisitResult.SKIP_SUBTREE;
                            }
                        }
                        return FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                        String name = file.getFileName().toString();
                        if (name.endsWith(".tmp")) {
                            return FileVisitResult.CONTINUE;
                        }
                        Path rel = dataDirectory.relativize(file);
                        Path dest = targetDir.resolve(rel);
                        if (dest.getParent() != null) {
                            Files.createDirectories(dest.getParent());
                        }
                        try {
                            Files.copy(file, dest, StandardCopyOption.REPLACE_EXISTING);
                            count[0]++;
                            bytes[0] += attrs.size();
                        } catch (NoSuchFileException ignored) {
                            // Transient file replaced concurrently by an async writer.
                        }
                        return FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult visitFileFailed(Path file, IOException exc) {
                        return FileVisitResult.CONTINUE;
                    }
                });
            }

            if (count[0] == 0) {
                deleteRecursively(targetDir);
                return new BackupSummary(targetDir.getFileName().toString(), targetDir, 0, 0L, Instant.now());
            }

            pruneSnapshots(backupsDirectory, logger);
            return new BackupSummary(targetDir.getFileName().toString(), targetDir, count[0], bytes[0], Instant.now());
        }
    }

    /**
     * Saves a copy of a single file before migrating/modifying it in place.
     */
    public Optional<Path> backupFileBeforeMigration(Path file, String reason, @Nullable Logger logger) {
        if (!enabled || !Files.isRegularFile(file)) {
            return Optional.empty();
        }
        synchronized (backupLock) {
            try {
                Path migrationsRoot = backupsDirectory.resolve(MIGRATIONS_DIR);
                Files.createDirectories(migrationsRoot);
                Path batchDir = uniqueDirectory(migrationsRoot, timestamp() + "_" + sanitizeLabel(reason));
                Path relative = relativeOrName(file);
                Path dest = batchDir.resolve(relative);
                if (dest.getParent() != null) {
                    Files.createDirectories(dest.getParent());
                }
                Files.copy(file, dest, StandardCopyOption.REPLACE_EXISTING);
                pruneDirectoryChildren(migrationsRoot, logger);
                return Optional.of(dest);
            } catch (IOException exception) {
                if (logger != null) {
                    logger.log(Level.WARNING, "Could not back up " + file.getFileName() + " before migration", exception);
                }
                return Optional.empty();
            }
        }
    }

    /**
     * Copies a corrupted configuration or data file into {@code backups/corrupted/} so manual edits are never lost.
     */
    public Optional<Path> quarantineCorrupted(Path file, @Nullable Logger logger) {
        if (!Files.isRegularFile(file)) {
            return Optional.empty();
        }
        synchronized (backupLock) {
            try {
                Path corruptedRoot = backupsDirectory.resolve(CORRUPTED_DIR);
                Files.createDirectories(corruptedRoot);
                Path batchDir = uniqueDirectory(corruptedRoot, timestamp() + "_" + sanitizeLabel(file.getFileName().toString()));
                Path relative = relativeOrName(file);
                Path dest = batchDir.resolve(relative);
                if (dest.getParent() != null) {
                    Files.createDirectories(dest.getParent());
                }
                Files.copy(file, dest, StandardCopyOption.REPLACE_EXISTING);
                pruneDirectoryChildren(corruptedRoot, logger);
                return Optional.of(dest);
            } catch (IOException exception) {
                if (logger != null) {
                    logger.log(Level.WARNING, "Could not quarantine corrupted file " + file.getFileName(), exception);
                }
                return Optional.empty();
            }
        }
    }

    /**
     * Lists full backup snapshots in {@code backups/} ordered newest-first.
     */
    public List<BackupSummary> listBackups() {
        if (!Files.isDirectory(backupsDirectory)) {
            return List.of();
        }
        List<BackupSummary> summaries = new ArrayList<>();
        try (var stream = Files.list(backupsDirectory)) {
            for (Path dir : stream.filter(Files::isDirectory).toList()) {
                String name = dir.getFileName().toString();
                if (name.equals(MIGRATIONS_DIR) || name.equals(CORRUPTED_DIR)) {
                    continue;
                }
                summaries.add(summarizeDirectory(dir));
            }
        } catch (IOException ignored) {
            return List.of();
        }
        summaries.sort(Comparator.comparing(BackupSummary::createdAt).reversed()
                .thenComparing(s -> chronologicalKey(s.name()), Comparator.reverseOrder())
                .thenComparing(BackupSummary::name, Comparator.reverseOrder()));
        return List.copyOf(summaries);
    }

    public String relativeDisplay(Path path) {
        Path normalized = path.toAbsolutePath().normalize();
        if (normalized.startsWith(dataDirectory)) {
            return dataDirectory.relativize(normalized).toString().replace('\\', '/');
        }
        return normalized.toString().replace('\\', '/');
    }

    private void pruneSnapshots(Path root, @Nullable Logger logger) {
        int limit = maxBackups;
        if (limit <= 0 || !Files.isDirectory(root)) {
            return;
        }
        try (var stream = Files.list(root)) {
            List<Path> dirs = stream
                    .filter(Files::isDirectory)
                    .filter(dir -> {
                        String name = dir.getFileName().toString();
                        return !name.equals(MIGRATIONS_DIR) && !name.equals(CORRUPTED_DIR);
                    })
                    .sorted(Comparator.comparing(BackupManager::lastModifiedSafe).reversed()
                            .thenComparing(p -> chronologicalKey(p.getFileName().toString()), Comparator.reverseOrder())
                            .thenComparing(p -> p.getFileName().toString(), Comparator.reverseOrder()))
                    .toList();
            for (int i = limit; i < dirs.size(); i++) {
                deleteRecursively(dirs.get(i));
            }
        } catch (IOException exception) {
            if (logger != null) {
                logger.log(Level.FINE, "Could not prune old backups", exception);
            }
        }
    }

    private void pruneDirectoryChildren(Path root, @Nullable Logger logger) {
        int limit = maxBackups;
        if (limit <= 0 || !Files.isDirectory(root)) {
            return;
        }
        try (var stream = Files.list(root)) {
            List<Path> dirs = stream
                    .filter(Files::isDirectory)
                    .sorted(Comparator.comparing(BackupManager::lastModifiedSafe).reversed()
                            .thenComparing(p -> chronologicalKey(p.getFileName().toString()), Comparator.reverseOrder())
                            .thenComparing(p -> p.getFileName().toString(), Comparator.reverseOrder()))
                    .toList();
            for (int i = limit; i < dirs.size(); i++) {
                deleteRecursively(dirs.get(i));
            }
        } catch (IOException exception) {
            if (logger != null) {
                logger.log(Level.FINE, "Could not prune old backup entries in " + root.getFileName(), exception);
            }
        }
    }

    private static BackupSummary summarizeDirectory(Path dir) {
        int[] files = {0};
        long[] bytes = {0L};
        try {
            Files.walkFileTree(dir, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    files[0]++;
                    bytes[0] += attrs.size();
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException ignored) {
        }
        return new BackupSummary(dir.getFileName().toString(), dir, files[0], bytes[0], lastModifiedSafe(dir));
    }

    private static Instant lastModifiedSafe(Path path) {
        try {
            return Files.getLastModifiedTime(path).toInstant();
        } catch (IOException ignored) {
            return Instant.EPOCH;
        }
    }

    private static @Nullable String readStoredVersion(Path versionFile) {
        if (!Files.isRegularFile(versionFile)) {
            return null;
        }
        try {
            String raw = Files.readString(versionFile, StandardCharsets.UTF_8).strip();
            return raw.isEmpty() ? null : raw;
        } catch (IOException ignored) {
            return null;
        }
    }

    private Path relativeOrName(Path file) {
        Path normalized = file.toAbsolutePath().normalize();
        if (normalized.startsWith(dataDirectory)) {
            return dataDirectory.relativize(normalized);
        }
        return normalized.getFileName();
    }

    private static Path uniqueDirectory(Path parent, String baseName) {
        Path candidate = parent.resolve(baseName);
        int suffix = 2;
        while (Files.exists(candidate)) {
            candidate = parent.resolve(String.format(Locale.ROOT, "%s-%02d", baseName, suffix++));
        }
        return candidate;
    }

    private static String chronologicalKey(String name) {
        Matcher matcher = TIMESTAMP_PATTERN.matcher(name);
        String ts = "";
        int seq = 0;
        while (matcher.find()) {
            ts = matcher.group(1);
            String seqGroup = matcher.group(2);
            seq = seqGroup != null ? Integer.parseInt(seqGroup) : 0;
        }
        return ts.isEmpty() ? name : String.format(Locale.ROOT, "%s-%06d", ts, seq);
    }

    private static String timestamp() {
        return LocalDateTime.now(ZoneId.systemDefault()).format(TIMESTAMP_FORMAT);
    }

    private static String sanitizeVersion(@Nullable String version) {
        String cleaned = version == null ? "" : version.strip().replaceAll("[^A-Za-z0-9._-]", "_");
        return cleaned.isEmpty() ? "unknown" : cleaned;
    }

    private static String sanitizeLabel(@Nullable String label) {
        String cleaned = label == null ? "" : label.strip().replaceAll("[^A-Za-z0-9._-]", "_");
        return cleaned.isEmpty() ? "backup" : cleaned;
    }

    private static void deleteRecursively(Path root) throws IOException {
        if (!Files.exists(root)) {
            return;
        }
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Files.deleteIfExists(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path dir, @Nullable IOException exc) throws IOException {
                Files.deleteIfExists(dir);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    public record BackupSummary(String name, Path directory, int fileCount, long totalBytes, Instant createdAt) {}
}
