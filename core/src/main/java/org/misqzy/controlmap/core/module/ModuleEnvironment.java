package org.misqzy.controlmap.core.module;

import java.io.InputStream;
import java.nio.file.Path;
import java.util.Optional;
import java.util.logging.Logger;

import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.config.BackupManager;

/**
 * Runtime host services exposed by ControlMap to its modules without coupling {@code :core} to Bukkit.
 */
public interface ModuleEnvironment {
    boolean isPluginPresent(String pluginName);

    boolean isPluginEnabled(String pluginName);

    Path dataDirectory();

    Logger logger();

    String pluginVersion();

    /**
     * Resolves an icon's raw image bytes from user overrides ({@code icons/}, {@code web/}) or bundled module resources.
     */
    Optional<byte[]> loadIconBytes(String iconPath);

    /**
     * Opens a bundled classpath resource from the plugin jar or any module.
     */
    Optional<InputStream> openResource(String path);

    /**
     * Returns the host platform plugin instance (e.g. {@code org.bukkit.plugin.java.JavaPlugin}).
     */
    Object pluginHandle();

    /**
     * Sends a formatted message (supporting {@code <fcolor:N>} tags) to a command sender.
     */
    default void sendMessage(Object sender, String message) {}

    /**
     * Schedules an asynchronous task via the host scheduler (Folia/Paper/Spigot safe).
     */
    default void runAsync(Runnable task) {
        task.run();
    }

    /**
     * Schedules a global/main-thread task via the host scheduler (Folia/Paper/Spigot safe).
     */
    default void runGlobal(Runnable task) {
        task.run();
    }

    /**
     * Schedules a task bound to the region owning {@code (world, chunkX, chunkZ)} on Folia,
     * falling back to {@link #runGlobal(Runnable)} on Paper/Spigot.
     */
    default void runAtLocation(Object world, int chunkX, int chunkZ, Runnable task) {
        runGlobal(task);
    }

    /**
     * Triggers an immediate source poll & map republish on the next tick.
     */
    default void requestRefresh() {}

    /**
     * Returns the host {@link BackupManager} used for pre-migration backups and corrupted file quarantine, if available.
     */
    default @Nullable BackupManager backupManager() {
        return null;
    }
}
