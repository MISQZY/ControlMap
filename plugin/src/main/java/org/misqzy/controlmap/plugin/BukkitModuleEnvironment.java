package org.misqzy.controlmap.plugin;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.config.BackupManager;
import org.misqzy.controlmap.core.module.ModuleEnvironment;

final class BukkitModuleEnvironment implements ModuleEnvironment {
    private final ControlMapPlugin plugin;
    private final Path dataDirectory;
    private final Set<ClassLoader> moduleClassLoaders = new CopyOnWriteArraySet<>();

    BukkitModuleEnvironment(ControlMapPlugin plugin) {
        this.plugin = plugin;
        this.dataDirectory = plugin.getDataFolder().toPath().toAbsolutePath().normalize();
    }

    void registerClassLoader(ClassLoader classLoader) {
        if (classLoader != plugin.getClass().getClassLoader()) {
            moduleClassLoaders.add(classLoader);
        }
    }

    void clearClassLoaders() {
        moduleClassLoaders.clear();
    }

    @Override
    public boolean isPluginPresent(String pluginName) {
        return plugin.getServer().getPluginManager().getPlugin(pluginName) != null;
    }

    @Override
    public boolean isPluginEnabled(String pluginName) {
        return plugin.getServer().getPluginManager().isPluginEnabled(pluginName);
    }

    @Override
    public Path dataDirectory() {
        return dataDirectory;
    }

    @Override
    public Logger logger() {
        return plugin.getLogger();
    }

    @Override
    @SuppressWarnings("deprecation") // Cross-server Bukkit API (Paper's getPluginMeta is Paper-only).
    public String pluginVersion() {
        return plugin.getDescription().getVersion();
    }

    @Override
    public Optional<byte[]> loadIconBytes(String iconPath) {
        if (iconPath.isBlank() || iconPath.contains("..") || iconPath.contains("\\") || iconPath.startsWith("/")) {
            return Optional.empty();
        }
        String fileName = iconPath.contains("/") ? iconPath.substring(iconPath.lastIndexOf('/') + 1) : iconPath;
        if (fileName.isEmpty()) {
            return Optional.empty();
        }
        boolean managedNamespace = iconPath.startsWith("control-map/");
        List<Path> fileCandidates = managedNamespace
                ? List.of(
                        dataDirectory.resolve("icons").resolve(iconPath),
                        dataDirectory.resolve("icons").resolve(fileName),
                        dataDirectory.resolve("web").resolve(iconPath),
                        dataDirectory.resolve("web").resolve(fileName),
                        dataDirectory.resolve(iconPath))
                : List.of(
                        dataDirectory.resolve("icons").resolve(iconPath),
                        dataDirectory.resolve("web").resolve(iconPath),
                        dataDirectory.resolve(iconPath));
        for (Path candidate : fileCandidates) {
            Path normalized = candidate.toAbsolutePath().normalize();
            if (normalized.startsWith(dataDirectory) && Files.isRegularFile(normalized)) {
                try {
                    return Optional.of(Files.readAllBytes(normalized));
                } catch (IOException exception) {
                    plugin.getLogger().log(Level.WARNING, "Could not read icon file " + normalized, exception);
                    return Optional.empty();
                }
            }
        }
        List<String> resourceCandidates = managedNamespace
                ? List.of(
                        "icons/" + iconPath,
                        "icons/control-map/" + fileName,
                        "icons/control-map/town-levels/" + fileName,
                        "icons/control-map/poi/" + fileName,
                        "icons/control-map/banners/" + fileName,
                        "icons/control-map/shops/" + fileName,
                        "icons/control-map/skyblock/" + fileName,
                        "icons/control-map/warps/" + fileName,
                        "icons/" + fileName,
                        "web/" + fileName)
                : List.of("icons/" + iconPath);
        for (String resourcePath : resourceCandidates) {
            Optional<InputStream> stream = openResource(resourcePath);
            if (stream.isPresent()) {
                try (InputStream in = stream.get()) {
                    return Optional.of(in.readAllBytes());
                } catch (IOException exception) {
                    plugin.getLogger().log(Level.WARNING, "Could not read bundled icon " + resourcePath, exception);
                    return Optional.empty();
                }
            }
        }
        return Optional.empty();
    }

    @Override
    public Optional<InputStream> openResource(String path) {
        String normalized = path.startsWith("/") ? path.substring(1) : path;
        if (normalized.isEmpty()) {
            return Optional.empty();
        }
        InputStream stream = plugin.getResource(normalized);
        if (stream != null) {
            return Optional.of(stream);
        }
        InputStream fromPlugin = plugin.getClass().getClassLoader().getResourceAsStream(normalized);
        if (fromPlugin != null) {
            return Optional.of(fromPlugin);
        }
        for (ClassLoader loader : moduleClassLoaders) {
            InputStream external = loader.getResourceAsStream(normalized);
            if (external != null) {
                return Optional.of(external);
            }
        }
        return Optional.empty();
    }

    @Override
    public Object pluginHandle() {
        return plugin;
    }

    @Override
    public void sendMessage(Object sender, String message) {
        if (sender instanceof CommandSender commandSender) {
            plugin.send(commandSender, message);
        }
    }

    @Override
    public void runAsync(Runnable task) {
        plugin.runAsyncTask(task);
    }

    @Override
    public void runGlobal(Runnable task) {
        plugin.runGlobalTask(task);
    }

    @Override
    public void runAtLocation(Object world, int chunkX, int chunkZ, Runnable task) {
        if (world instanceof World bukkitWorld) {
            plugin.runAtLocationTask(bukkitWorld, chunkX, chunkZ, task);
        } else {
            plugin.runGlobalTask(task);
        }
    }

    @Override
    public void requestRefresh() {
        plugin.requestImmediateRefresh();
    }

    @Override
    public @Nullable BackupManager backupManager() {
        return plugin.backupManager();
    }
}
