package org.misqzy.controlmap.core.config;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.util.AtomicFiles;

/**
 * Protects persistent player-generated data files (such as {@code pois.yaml} and {@code banners.yaml})
 * with a rolling {@code .bak} snapshot on every save and automatic corruption quarantine + recovery on load.
 */
public final class SafeDataFile {
    public static final String SCHEMA_VERSION_KEY = "schema-version";

    private final Path file;
    private final Path backupFile;
    private final @Nullable BackupManager backupManager;
    private final @Nullable Logger logger;

    public SafeDataFile(Path file, @Nullable BackupManager backupManager, @Nullable Logger logger) {
        this.file = file.toAbsolutePath().normalize();
        this.backupFile = this.file.resolveSibling(this.file.getFileName() + ".bak");
        this.backupManager = backupManager;
        this.logger = logger;
    }

    public Path file() {
        return file;
    }

    public Path backupFile() {
        return backupFile;
    }

    /**
     * Loads data via {@code reader}. If the primary file fails to load, quarantines the corrupted primary file
     * and attempts recovery from the rolling {@code .bak} snapshot.
     */
    public <T, E extends Exception> LoadOutcome<T> loadWithRecovery(DataReader<T, E> reader, T emptyValue) throws E, IOException {
        if (Files.notExists(file)) {
            if (Files.isRegularFile(backupFile)) {
                try {
                    T recovered = reader.read(backupFile);
                    try {
                        AtomicFiles.writeBytes(file, Files.readAllBytes(backupFile), true);
                    } catch (IOException ignored) {
                        // Best-effort restore of missing primary file.
                    }
                    if (logger != null) {
                        logger.warning("Primary data file " + file.getFileName()
                                + " was missing; recovered from " + backupFile.getFileName());
                    }
                    return new LoadOutcome<>(recovered, true);
                } catch (RuntimeException programmingError) {
                    throw programmingError;
                } catch (Exception ignored) {
                    // Fall through to emptyValue if backup is also unusable.
                }
            }
            return new LoadOutcome<>(emptyValue, false);
        }

        try {
            return new LoadOutcome<>(reader.read(file), false);
        } catch (RuntimeException programmingError) {
            throw programmingError;
        } catch (Exception primaryFailure) {
            quarantinePrimary(primaryFailure);
            if (Files.isRegularFile(backupFile)) {
                try {
                    T recovered = reader.read(backupFile);
                    AtomicFiles.writeBytes(file, Files.readAllBytes(backupFile), true);
                    if (logger != null) {
                        logger.warning("Recovered " + file.getFileName() + " from rolling backup "
                                + backupFile.getFileName() + " after load failure");
                    }
                    return new LoadOutcome<>(recovered, true);
                } catch (Exception backupFailure) {
                    primaryFailure.addSuppressed(backupFailure);
                }
            }
            if (primaryFailure instanceof IOException io) {
                throw io;
            }
            @SuppressWarnings("unchecked")
            E typed = (E) primaryFailure;
            throw typed;
        }
    }

    /**
     * Copies the existing primary file to {@code .bak} atomically before atomically writing {@code content}.
     */
    public void saveAtomically(CharSequence content) throws IOException {
        if (Files.isRegularFile(file)) {
            try {
                AtomicFiles.writeBytes(backupFile, Files.readAllBytes(file), true);
            } catch (IOException exception) {
                if (logger != null) {
                    logger.log(Level.FINE, "Could not refresh rolling backup " + backupFile.getFileName(), exception);
                }
            }
        }
        AtomicFiles.writeString(file, content, true);
    }

    private void quarantinePrimary(Exception cause) {
        if (backupManager != null) {
            Optional<Path> quarantined = backupManager.quarantineCorrupted(file, logger);
            if (quarantined.isPresent() && logger != null) {
                logger.log(Level.WARNING, "Failed to load " + file.getFileName()
                        + "; quarantined corrupted copy to " + backupManager.relativeDisplay(quarantined.get()), cause);
                return;
            }
        }
        if (logger != null) {
            logger.log(Level.WARNING, "Failed to load " + file.getFileName(), cause);
        }
    }

    @FunctionalInterface
    public interface DataReader<T, E extends Exception> {
        T read(Path source) throws E, IOException;
    }

    public record LoadOutcome<T>(T data, boolean recoveredFromBackup) {}
}
