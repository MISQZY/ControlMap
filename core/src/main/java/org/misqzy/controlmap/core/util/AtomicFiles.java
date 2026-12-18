package org.misqzy.controlmap.core.util;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

import lombok.experimental.UtilityClass;

/**
 * Utility for writing files atomically via a temporary file in the target directory.
 */
@UtilityClass
public final class AtomicFiles {
    public static void writeString(Path target, CharSequence content, boolean replaceExisting) throws IOException {
        writeBytes(target, content.toString().getBytes(StandardCharsets.UTF_8), replaceExisting);
    }

    public static void writeBytes(Path target, byte[] content, boolean replaceExisting) throws IOException {
        Path normalized = target.toAbsolutePath().normalize();
        Path parent = normalized.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        String prefix = "." + normalized.getFileName().toString() + ".";
        Path temporary = Files.createTempFile(parent, prefix, ".tmp");
        try {
            Files.write(temporary, content);
            if (!replaceExisting) {
                Files.move(temporary, normalized);
                return;
            }
            try {
                Files.move(temporary, normalized, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException exception) {
                Files.move(temporary, normalized, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            try {
                Files.deleteIfExists(temporary);
            } catch (IOException ignored) {
                // Do not mask primary exception during cleanup.
            }
        }
    }
}
