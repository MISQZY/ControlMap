package org.misqzy.controlmap.plugin;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;

import lombok.Getter;
import lombok.experimental.Accessors;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.command.RemoteConsoleCommandSender;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.ControlMapAPI;
import org.misqzy.controlmap.core.config.BackupManager;
import org.misqzy.controlmap.core.model.FrameMetadata;
import org.misqzy.controlmap.core.model.IconSpec;
import org.misqzy.controlmap.core.model.LayerDescriptor;
import org.misqzy.controlmap.core.module.ControlMapRegistry;
import org.misqzy.controlmap.core.module.DebugInfo;
import org.misqzy.controlmap.core.module.MapPlatformContext;
import org.misqzy.controlmap.core.module.MapPlatformModule;
import org.misqzy.controlmap.core.module.MarkerTransferCapable;
import org.misqzy.controlmap.core.module.ModuleEnvironment;
import org.misqzy.controlmap.core.module.SourceContext;
import org.misqzy.controlmap.core.module.TerritorySourceModule;
import org.misqzy.controlmap.core.util.AtomicFiles;
import org.misqzy.controlmap.plugin.PluginScheduler.ScheduledTask;
import org.misqzy.controlmap.plugin.config.CommandMessage;
import org.misqzy.controlmap.plugin.config.CoreSettings;
import org.misqzy.controlmap.plugin.config.LegacyConfigMigrator;

/**
 * Modular ControlMap Bukkit/Paper/Folia plugin entrypoint.
 * Coordinates dynamically discovered {@link TerritorySourceModule}s and {@link MapPlatformModule}s.
 */
public final class ControlMapPlugin extends JavaPlugin {
    private final ControlMapRegistry registry = new ControlMapRegistry();
    private final Map<String, MapPlatformModule> preloadedMaps = new LinkedHashMap<>();
    private final List<TerritorySourceModule> activeSources = new CopyOnWriteArrayList<>();
    private final List<MapPlatformModule> activeMaps = new CopyOnWriteArrayList<>();
    private final AtomicBoolean reloading = new AtomicBoolean();
    private final AtomicBoolean registryRefreshScheduled = new AtomicBoolean();
    private final AtomicBoolean pendingRegistryRefresh = new AtomicBoolean();

    @Getter
    @Accessors(fluent = true)
    private volatile @Nullable CoreSettings settings;
    @Getter
    @Accessors(fluent = true)
    private volatile @Nullable BackupManager backupManager;
    private volatile @Nullable BukkitModuleEnvironment environment;
    private volatile @Nullable PluginScheduler scheduler;
    private volatile @Nullable UpdateChecker updateChecker;
    @Getter
    @Accessors(fluent = true)
    private volatile @Nullable ControlMapEngine engine;
    private volatile @Nullable ScheduledTask reloadTask;
    private volatile List<String> cachedExportFiles = List.of();
    private volatile long exportFilesCacheUpdatedAtNanos;
    private final AtomicBoolean exportFilesRefreshing = new AtomicBoolean();

    @Override
    public void onLoad() {
        environment = new BukkitModuleEnvironment(this);
        LegacyConfigMigrator.migrateIfNeeded(getDataFolder().toPath(), getLogger());
        backupManager = new BackupManager(getDataFolder().toPath());
        preconfigureBackupPolicy(getDataFolder().toPath(), backupManager);
        backupManager.backupUpgradeIfNeeded(environment.pluginVersion(), getLogger());
        registry.discoverServices(getClassLoader(), getLogger());
        ControlMapAPI.bind(registry, this, this::requestImmediateRefresh, this::requestFullRescan);

        try {
            settings = CoreSettings.load(getDataFolder().toPath(), backupManager, getLogger());
            backupManager.configure(settings.backupsEnabled(), settings.maxBackups());
        } catch (IOException | InvalidConfigurationException | IllegalArgumentException exception) {
            getLogger().log(Level.SEVERE, "Could not load ControlMap configuration", exception);
            return;
        }

        // Allow sources that require early onLoad hooks (e.g. WorldGuard custom flag registration) to initialize.
        for (var entry : registry.sourceFactories().entrySet()) {
            String sourceId = entry.getKey();
            if (!settings.isSourceEnabled(sourceId)) {
                continue;
            }
            try {
                TerritorySourceModule source = entry.getValue().get();
                source.onLoad(environment);
            } catch (LinkageError ignored) {
                // Target source plugin is not installed on this server.
            } catch (RuntimeException exception) {
                getLogger().log(Level.WARNING, "Could not preload source module " + sourceId, exception);
            }
        }

        // Allow map platforms that require early onLoad hooks (e.g. BlueMap web asset registration) to initialize.
        for (var entry : registry.mapPlatformFactories().entrySet()) {
            String mapId = entry.getKey();
            if (!settings.isMapEnabled(mapId)) {
                continue;
            }
            try {
                MapPlatformModule map = entry.getValue().get();
                map.onLoad(createMapContext(map.id()));
                preloadedMaps.put(map.id(), map);
            } catch (LinkageError ignored) {
                // Target map plugin is not installed on this server.
            } catch (RuntimeException exception) {
                getLogger().log(Level.WARNING, "Could not preload map module " + mapId, exception);
            }
        }
    }

    @Override
    public void onEnable() {
        if (settings == null || environment == null) {
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        scheduler = PluginScheduler.create(this);

        var command = Objects.requireNonNull(getCommand("controlmap"));
        var handler = new ControlMapCommand(this);
        command.setExecutor(handler);
        command.setTabCompleter(handler);

        startRuntime(false);
        registry.setChangeListener(this::onRegistryChanged);
        if (settings.updateCheckerEnabled()) {
            var checker = new UpdateChecker(this, environment, environment.pluginVersion());
            checker.start(scheduler);
            updateChecker = checker;
        }
    }

    @Override
    public void onDisable() {
        var checker = updateChecker;
        updateChecker = null;
        if (checker != null) {
            checker.stop();
        }
        registry.setChangeListener(null);
        reloading.set(false);
        ScheduledTask pendingReload = reloadTask;
        if (pendingReload != null) {
            pendingReload.cancel();
            reloadTask = null;
        }
        Set<MapPlatformModule> disabled = Collections.newSetFromMap(new IdentityHashMap<>());
        disabled.addAll(activeMaps);
        stopRuntime();
        for (MapPlatformModule map : preloadedMaps.values()) {
            if (disabled.add(map)) {
                try {
                    map.disable();
                } catch (Throwable ignored) {
                }
            }
        }
        preloadedMaps.clear();
        if (environment != null) {
            environment.clearClassLoaders();
        }
        ControlMapAPI.unbind(this);
    }

    private void onRegistryChanged() {
        if (!isEnabled() || scheduler == null) {
            return;
        }
        if (reloading.get()) {
            pendingRegistryRefresh.set(true);
            return;
        }
        if (registryRefreshScheduled.compareAndSet(false, true)) {
            try {
                scheduler.runGlobal(() -> {
                    registryRefreshScheduled.set(false);
                    if (!isEnabled()) {
                        return;
                    }
                    if (reloading.get()) {
                        pendingRegistryRefresh.set(true);
                        return;
                    }
                    stopRuntime();
                    startRuntime(false);
                });
            } catch (RuntimeException exception) {
                registryRefreshScheduled.set(false);
            }
        }
    }

    void reloadSettings(CommandSender sender) {
        if (!reloading.compareAndSet(false, true)) {
            send(sender, CommandMessage.RELOAD_IN_PROGRESS);
            return;
        }
        Path directory = getDataFolder().toPath();
        PluginScheduler activeScheduler = Objects.requireNonNull(scheduler);
        try {
            reloadTask = activeScheduler.runAsync(() -> {
                CoreSettings updated = null;
                Throwable failure = null;
                try {
                    updated = CoreSettings.load(directory, backupManager, getLogger());
                } catch (Throwable caught) {
                    failure = caught;
                }
                if (!isEnabled()) {
                    reloading.set(false);
                    return;
                }
                CoreSettings finalUpdated = updated;
                Throwable finalFailure = failure;
                try {
                    activeScheduler.runGlobal(() -> completeReload(sender, finalUpdated, finalFailure));
                } catch (RuntimeException ignored) {
                    reloading.set(false);
                }
            });
        } catch (RuntimeException exception) {
            reloading.set(false);
            getLogger().log(Level.WARNING, "Could not schedule ControlMap reload", exception);
            send(sender, CommandMessage.RELOAD_FAILED);
            return;
        }
        send(sender, CommandMessage.RELOAD_STARTED);
    }

    private void completeReload(CommandSender sender, @Nullable CoreSettings updated, @Nullable Throwable failure) {
        if (!reloading.get() || !isEnabled()) {
            return;
        }
        reloadTask = null;
        CommandMessage result = CommandMessage.RELOAD_FAILED;
        boolean triggerPendingRegistry = false;
        try {
            if (failure != null || updated == null) {
                getLogger().log(Level.WARNING, "Could not reload ControlMap configuration", failure);
                triggerPendingRegistry = pendingRegistryRefresh.getAndSet(false);
            } else {
                pendingRegistryRefresh.set(false);
                CoreSettings previous = settings;
                BackupManager manager = backupManager;
                boolean prevBackupsEnabled = manager != null && manager.enabled();
                int prevMaxBackups = manager != null ? manager.maxBackups() : BackupManager.DEFAULT_MAX_BACKUPS;
                try {
                    stopRuntime();
                    settings = updated;
                    if (manager != null) {
                        manager.configure(updated.backupsEnabled(), updated.maxBackups());
                    }
                    startRuntime(true);
                    result = CommandMessage.RELOAD_SUCCESS;
                } catch (RuntimeException exception) {
                    getLogger().log(Level.WARNING, "Could not apply reloaded ControlMap configuration", exception);
                    stopRuntime();
                    settings = previous;
                    if (manager != null) {
                        manager.configure(prevBackupsEnabled, prevMaxBackups);
                    }
                    try {
                        startRuntime(false);
                    } catch (RuntimeException rollbackException) {
                        getLogger().log(Level.SEVERE, "Could not restore previous ControlMap configuration", rollbackException);
                    }
                }
            }
        } finally {
            reloading.set(false);
        }
        if (triggerPendingRegistry) {
            onRegistryChanged();
        }
        if (sender instanceof RemoteConsoleCommandSender) {
            getLogger().info(ChatText.plain(Objects.requireNonNull(settings).commandMessages().get(result)));
        } else {
            send(sender, result);
        }
    }

    void createManualBackup(CommandSender sender) {
        BackupManager manager = backupManager;
        PluginScheduler activeScheduler = scheduler;
        if (manager == null || activeScheduler == null) {
            send(sender, CommandMessage.BACKUP_FAILED);
            return;
        }
        send(sender, CommandMessage.BACKUP_STARTED);
        try {
            activeScheduler.runAsync(() -> {
                BackupManager.BackupSummary summary = null;
                Throwable failure = null;
                try {
                    summary = manager.createFullBackup("manual", getLogger());
                } catch (Throwable caught) {
                    failure = caught;
                }
                if (!isEnabled()) {
                    return;
                }
                BackupManager.BackupSummary finalSummary = summary;
                Throwable finalFailure = failure;
                try {
                    activeScheduler.runGlobal(() -> {
                        if (!isEnabled()) {
                            return;
                        }
                        CoreSettings current = settings;
                        if (current == null) {
                            return;
                        }
                        if (finalFailure != null || finalSummary == null) {
                            getLogger().log(Level.WARNING, "Could not create manual ControlMap backup", finalFailure);
                            sendCommandOutput(sender, current.commandMessages().get(CommandMessage.BACKUP_FAILED));
                        } else if (finalSummary.fileCount() == 0) {
                            sendCommandOutput(sender, current.commandMessages().get(CommandMessage.BACKUP_EMPTY));
                        } else {
                            String msg = current.commandMessages().get(CommandMessage.BACKUP_SUCCESS)
                                    .replace("{files}", Integer.toString(finalSummary.fileCount()))
                                    .replace("{size}", formatBytes(finalSummary.totalBytes()))
                                    .replace("{path}", ControlMapCommand.escapeTags(manager.relativeDisplay(finalSummary.directory())));
                            sendCommandOutput(sender, msg);
                        }
                    });
                } catch (RuntimeException ignored) {
                }
            });
        } catch (RuntimeException exception) {
            getLogger().log(Level.WARNING, "Could not schedule ControlMap backup task", exception);
            send(sender, CommandMessage.BACKUP_FAILED);
        }
    }

    List<BackupManager.BackupSummary> listBackups() {
        BackupManager manager = backupManager;
        return manager == null ? List.of() : manager.listBackups();
    }

    void listBackupsAsync(java.util.function.Consumer<List<BackupManager.BackupSummary>> callback) {
        BackupManager manager = backupManager;
        PluginScheduler activeScheduler = scheduler;
        if (manager == null) {
            callback.accept(List.of());
            return;
        }
        if (activeScheduler == null) {
            callback.accept(manager.listBackups());
            return;
        }
        try {
            activeScheduler.runAsync(() -> {
                List<BackupManager.BackupSummary> backups = manager.listBackups();
                if (!isEnabled()) {
                    return;
                }
                try {
                    activeScheduler.runGlobal(() -> {
                        if (isEnabled()) {
                            callback.accept(backups);
                        }
                    });
                } catch (RuntimeException exception) {
                    getLogger().log(Level.FINE, "Could not deliver backup list on global thread", exception);
                }
            });
        } catch (RuntimeException exception) {
            getLogger().log(Level.FINE, "Could not schedule async backup list", exception);
            callback.accept(manager.listBackups());
        }
    }

    List<String> transferableSourceIds() {
        return activeSources.stream()
                .filter(s -> s instanceof MarkerTransferCapable)
                .map(TerritorySourceModule::id)
                .sorted()
                .toList();
    }

    List<String> listExportFiles() {
        long now = System.nanoTime();
        long ageNanos = now - exportFilesCacheUpdatedAtNanos;
        if (exportFilesCacheUpdatedAtNanos == 0L || ageNanos > java.util.concurrent.TimeUnit.SECONDS.toNanos(5)) {
            refreshExportFilesAsync();
        }
        return cachedExportFiles;
    }

    private void refreshExportFilesAsync() {
        if (!exportFilesRefreshing.compareAndSet(false, true)) {
            return;
        }
        PluginScheduler activeScheduler = scheduler;
        Runnable scan = () -> {
            try {
                cachedExportFiles = scanExportFiles(getDataFolder().toPath().resolve("exports"));
                exportFilesCacheUpdatedAtNanos = System.nanoTime();
            } finally {
                exportFilesRefreshing.set(false);
            }
        };
        if (activeScheduler != null) {
            try {
                activeScheduler.runAsync(scan);
                return;
            } catch (RuntimeException ignored) {
                exportFilesRefreshing.set(false);
            }
        }
        scan.run();
    }

    static List<String> scanExportFiles(Path exportsDir) {
        if (!java.nio.file.Files.isDirectory(exportsDir)) {
            return List.of();
        }
        try (var stream = java.nio.file.Files.list(exportsDir)) {
            return stream
                    .filter(java.nio.file.Files::isRegularFile)
                    .map(p -> p.getFileName().toString())
                    .filter(name -> name.toLowerCase(java.util.Locale.ROOT).endsWith(".json"))
                    .sorted(Comparator.reverseOrder())
                    .limit(50)
                    .toList();
        } catch (IOException ignored) {
            return List.of();
        }
    }

    static @Nullable String normalizeSafeExportFileName(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.strip();
        if (trimmed.contains("/") || trimmed.contains("\\") || trimmed.contains("..")
                || trimmed.startsWith(".") || trimmed.length() > 128) {
            return null;
        }
        String withExt = trimmed.toLowerCase(java.util.Locale.ROOT).endsWith(".json")
                ? trimmed
                : trimmed + ".json";
        if (!withExt.matches("[a-zA-Z0-9._-]+\\.json")) {
            return null;
        }
        return withExt;
    }

    void exportMarkers(CommandSender sender, String rawSourceId) {
        CoreSettings current = settings;
        PluginScheduler activeScheduler = scheduler;
        if (current == null) {
            return;
        }
        String sourceId = rawSourceId.strip().toLowerCase(java.util.Locale.ROOT);
        MarkerTransferCapable capable = findTransferableSource(sourceId);
        if (capable == null) {
            sendCommandOutput(sender, current.commandMessages().get(CommandMessage.EXPORT_UNAVAILABLE)
                    .replace("{source}", ControlMapCommand.escapeTags(sourceId)));
            return;
        }
        String json;
        try {
            json = capable.exportJson();
        } catch (RuntimeException exception) {
            getLogger().log(Level.WARNING, "Could not serialize markers for source " + sourceId, exception);
            sendCommandOutput(sender, current.commandMessages().get(CommandMessage.EXPORT_FAILED)
                    .replace("{source}", ControlMapCommand.escapeTags(sourceId)));
            return;
        }

        String stamp = java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
                .withZone(java.time.ZoneOffset.UTC)
                .format(java.time.Instant.now());
        String fileName = sourceId + "-" + stamp + ".json";
        Path target = getDataFolder().toPath().resolve("exports").resolve(fileName);
        long bytes = json.getBytes(java.nio.charset.StandardCharsets.UTF_8).length;

        Runnable writeTask = () -> {
            IOException failure = null;
            try {
                AtomicFiles.writeString(target, json, false);
                cachedExportFiles = scanExportFiles(target.getParent());
                exportFilesCacheUpdatedAtNanos = System.nanoTime();
            } catch (IOException exception) {
                failure = exception;
            }
            IOException finalFailure = failure;
            Runnable reply = () -> {
                if (!isEnabled()) {
                    return;
                }
                CoreSettings latest = settings;
                if (latest == null) {
                    return;
                }
                if (finalFailure != null) {
                    getLogger().log(Level.WARNING, "Could not write export file " + target, finalFailure);
                    sendCommandOutput(sender, latest.commandMessages().get(CommandMessage.EXPORT_FAILED)
                            .replace("{source}", ControlMapCommand.escapeTags(sourceId)));
                } else {
                    sendCommandOutput(sender, latest.commandMessages().get(CommandMessage.EXPORT_SUCCESS)
                            .replace("{source}", ControlMapCommand.escapeTags(sourceId))
                            .replace("{size}", formatBytes(bytes))
                            .replace("{path}", ControlMapCommand.escapeTags("exports/" + fileName)));
                }
            };
            if (activeScheduler != null) {
                try {
                    activeScheduler.runGlobal(reply);
                } catch (RuntimeException ignored) {
                }
            } else {
                reply.run();
            }
        };

        if (activeScheduler != null) {
            activeScheduler.runAsync(writeTask);
        } else {
            writeTask.run();
        }
    }

    void importMarkers(CommandSender sender, String rawFileName, boolean replaceExisting) {
        CoreSettings current = settings;
        PluginScheduler activeScheduler = scheduler;
        if (current == null) {
            return;
        }
        String fileName = normalizeSafeExportFileName(rawFileName);
        if (fileName == null) {
            sendCommandOutput(sender, current.commandMessages().get(CommandMessage.IMPORT_INVALID_FILE)
                    .replace("{file}", ControlMapCommand.escapeTags(rawFileName)));
            return;
        }
        String sourceId = "poi";
        if (findTransferableSource(sourceId) == null) {
            sendCommandOutput(sender, current.commandMessages().get(CommandMessage.EXPORT_UNAVAILABLE)
                    .replace("{source}", sourceId));
            return;
        }
        Path exportsDir = getDataFolder().toPath().resolve("exports").toAbsolutePath().normalize();
        Path file = exportsDir.resolve(fileName).normalize();
        if (!file.startsWith(exportsDir)) {
            sendCommandOutput(sender, current.commandMessages().get(CommandMessage.IMPORT_INVALID_FILE)
                    .replace("{file}", ControlMapCommand.escapeTags(rawFileName)));
            return;
        }

        Runnable readTask = () -> {
            if (!java.nio.file.Files.isRegularFile(file)) {
                deliverGlobal(activeScheduler, () -> {
                    CoreSettings latest = settings;
                    if (latest != null) {
                        sendCommandOutput(sender, latest.commandMessages().get(CommandMessage.IMPORT_NOT_FOUND)
                                .replace("{file}", ControlMapCommand.escapeTags(fileName)));
                    }
                });
                return;
            }
            String json;
            try {
                json = java.nio.file.Files.readString(file, java.nio.charset.StandardCharsets.UTF_8);
            } catch (IOException exception) {
                getLogger().log(Level.WARNING, "Could not read export file " + file, exception);
                deliverGlobal(activeScheduler, () -> {
                    CoreSettings latest = settings;
                    if (latest != null) {
                        sendCommandOutput(sender, latest.commandMessages().get(CommandMessage.IMPORT_FAILED)
                                .replace("{file}", ControlMapCommand.escapeTags(fileName))
                                .replace("{error}", ControlMapCommand.escapeTags(
                                        exception.getMessage() != null ? exception.getMessage() : "I/O error")));
                    }
                });
                return;
            }
            deliverGlobal(activeScheduler, () -> {
                CoreSettings latest = settings;
                if (latest == null) {
                    return;
                }
                MarkerTransferCapable capable = findTransferableSource(sourceId);
                if (capable == null) {
                    sendCommandOutput(sender, latest.commandMessages().get(CommandMessage.EXPORT_UNAVAILABLE)
                            .replace("{source}", sourceId));
                    return;
                }
                try {
                    MarkerTransferCapable.ImportReport report = capable.importJson(json, replaceExisting);
                    sendCommandOutput(sender, latest.commandMessages().get(CommandMessage.IMPORT_SUCCESS)
                            .replace("{source}", sourceId)
                            .replace("{file}", ControlMapCommand.escapeTags(fileName))
                            .replace("{imported}", Integer.toString(report.imported()))
                            .replace("{replaced}", Integer.toString(report.replaced()))
                            .replace("{skipped}", Integer.toString(report.skipped())));
                } catch (IllegalArgumentException | IllegalStateException exception) {
                    sendCommandOutput(sender, latest.commandMessages().get(CommandMessage.IMPORT_FAILED)
                            .replace("{file}", ControlMapCommand.escapeTags(fileName))
                            .replace("{error}", ControlMapCommand.escapeTags(
                                    exception.getMessage() != null ? exception.getMessage() : "invalid JSON")));
                }
            });
        };

        if (activeScheduler != null) {
            activeScheduler.runAsync(readTask);
        } else {
            readTask.run();
        }
    }

    private void deliverGlobal(@Nullable PluginScheduler activeScheduler, Runnable task) {
        if (!isEnabled()) {
            return;
        }
        if (activeScheduler != null) {
            try {
                activeScheduler.runGlobal(() -> {
                    if (isEnabled()) {
                        task.run();
                    }
                });
            } catch (RuntimeException ignored) {
            }
        } else {
            task.run();
        }
    }

    private @Nullable MarkerTransferCapable findTransferableSource(String sourceId) {
        for (TerritorySourceModule source : activeSources) {
            if (source.id().equalsIgnoreCase(sourceId) && source instanceof MarkerTransferCapable capable) {
                return capable;
            }
        }
        return null;
    }

    private void sendCommandOutput(CommandSender sender, String message) {
        if (sender instanceof RemoteConsoleCommandSender) {
            getLogger().info(ChatText.plain(message));
        } else {
            send(sender, message);
        }
    }

    static String formatBytes(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        if (bytes < 1024 * 1024) {
            return String.format(java.util.Locale.ROOT, "%.1f KB", bytes / 1024.0);
        }
        return String.format(java.util.Locale.ROOT, "%.2f MB", bytes / (1024.0 * 1024.0));
    }

    private static void preconfigureBackupPolicy(Path directory, BackupManager manager) {
        Path configPath = directory.resolve("config.yaml");
        if (!java.nio.file.Files.isRegularFile(configPath)) {
            return;
        }
        try {
            var yaml = new org.bukkit.configuration.file.YamlConfiguration();
            yaml.load(configPath.toFile());
            boolean enabled = yaml.getBoolean("backups.enabled", true);
            int maxCount = Math.max(0, yaml.getInt("backups.max-count", BackupManager.DEFAULT_MAX_BACKUPS));
            manager.configure(enabled, maxCount);
        } catch (Exception ignored) {
            // Keep safe defaults when config.yaml is malformed; ManagedYamlConfig will quarantine it next.
        }
    }

    void send(CommandSender sender, CommandMessage key) {
        send(sender, Objects.requireNonNull(settings).commandMessages().get(key));
    }

    void send(CommandSender sender, String message) {
        if (Objects.requireNonNull(settings).flectonePulseMessageDispatch() && sender instanceof Player player
                && FlectonePulseMessages.trySend(player, ChatText.withPulsePalette(message), getLogger())) {
            return;
        }
        sender.sendMessage(ChatText.plain(message));
    }

    void runAsyncTask(Runnable task) {
        if (!isEnabled()) {
            return;
        }
        var active = scheduler;
        if (active != null) {
            try {
                active.runAsync(task);
            } catch (RuntimeException exception) {
                getLogger().log(Level.FINE, "Could not schedule async task", exception);
            }
        } else {
            task.run();
        }
    }

    void runGlobalTask(Runnable task) {
        if (!isEnabled()) {
            return;
        }
        var active = scheduler;
        if (active != null) {
            try {
                active.runGlobal(task);
            } catch (RuntimeException exception) {
                getLogger().log(Level.FINE, "Could not schedule global task", exception);
            }
        } else {
            task.run();
        }
    }

    void runAtLocationTask(World world, int chunkX, int chunkZ, Runnable task) {
        if (!isEnabled()) {
            return;
        }
        var active = scheduler;
        if (active != null) {
            try {
                active.runAtLocation(world, chunkX, chunkZ, task);
            } catch (RuntimeException exception) {
                getLogger().log(Level.FINE, "Could not schedule location task", exception);
            }
        } else {
            task.run();
        }
    }

    void requestImmediateRefresh() {
        var running = engine;
        if (running != null) {
            running.requestImmediatePoll();
        }
    }

    void requestFullRescan() {
        var running = engine;
        if (running != null) {
            running.requestFullRescan();
        }
    }

    List<String> activeSourceNames() {
        return activeSources.stream().map(TerritorySourceModule::displayName).toList();
    }

    List<String> activeMapNames() {
        List<String> names = new ArrayList<>(activeMaps.size());
        for (MapPlatformModule map : activeMaps) {
            try {
                names.add(map.displayName() + (map.isReady() ? "" : " (waiting)"));
            } catch (RuntimeException | LinkageError exception) {
                getLogger().log(Level.FINE, "Could not query readiness of " + map.displayName(), exception);
                names.add(map.displayName() + " (error)");
            }
        }
        return List.copyOf(names);
    }

    UpdateChecker.UpdateStatus updateStatus() {
        UpdateChecker checker = updateChecker;
        if (checker != null) {
            return checker.status();
        }
        String version = environment != null ? environment.pluginVersion() : "unknown";
        return UpdateChecker.UpdateStatus.disabled(version);
    }

    List<String> debugCompletions() {
        List<String> results = new ArrayList<>();
        for (TerritorySourceModule source : activeSources) {
            try {
                results.addAll(source.debugCompletions());
            } catch (RuntimeException | LinkageError exception) {
                getLogger().log(Level.FINE, "Could not collect debug completions from " + source.displayName(), exception);
            }
        }
        return List.copyOf(results);
    }

    Optional<DebugInfo> inspectDebug(String query) {
        for (TerritorySourceModule source : activeSources) {
            try {
                Optional<DebugInfo> info = source.inspectDebug(query);
                if (info.isPresent()) {
                    return info;
                }
            } catch (RuntimeException | LinkageError exception) {
                getLogger().log(Level.WARNING, "Could not inspect debug target via " + source.displayName(), exception);
            }
        }
        return Optional.empty();
    }

    private void startRuntime(boolean strictReload) {
        CoreSettings current = Objects.requireNonNull(settings);
        BukkitModuleEnvironment env = Objects.requireNonNull(environment);
        Path modulesRoot = getDataFolder().toPath().resolve("modules");

        // 1. Enable all available & enabled territory source modules.
        for (var entry : registry.sourceFactories().entrySet()) {
            String sourceId = entry.getKey();
            if (!current.isSourceEnabled(sourceId)) {
                continue;
            }
            TerritorySourceModule source;
            try {
                source = entry.getValue().get();
            } catch (RuntimeException | LinkageError exception) {
                getLogger().log(Level.WARNING, "Could not instantiate source module " + sourceId, exception);
                continue;
            }
            if (!isSourceAvailableSafely(source, env)) {
                continue;
            }
            env.registerClassLoader(source.getClass().getClassLoader());
            var context = new SourceContext(env, modulesRoot.resolve(source.id()),
                    current.localization(), current.ignoredWorlds(), this::requestImmediateRefresh, current.database());
            try {
                source.enable(context);
                if (source.isActive()) {
                    activeSources.add(source);
                }
            } catch (Exception | LinkageError exception) {
                try {
                    source.disable();
                } catch (Throwable ignored) {
                }
                if (strictReload && exception instanceof Exception) {
                    throw new IllegalStateException("Could not enable source module " + source.displayName(), exception);
                }
                getLogger().log(Level.WARNING, "Could not enable source module " + source.displayName(), exception);
            }
        }

        // Bind a friendly fallback handler to /poi if the POI source module is disabled.
        var poiCommand = getCommand("poi");
        if (poiCommand != null && activeSources.stream().noneMatch(source -> source.id().equals("poi"))) {
            String disabledMessage = current.localization().text("poi.commands.module-disabled",
                    "The POI module is currently disabled in ControlMap config.yaml.");
            poiCommand.setExecutor((sender, cmd, label, args) -> {
                send(sender, disabledMessage);
                return true;
            });
            poiCommand.setTabCompleter((sender, cmd, alias, args) -> List.of());
        }

        // 2. Build unified FrameMetadata from all active sources.
        FrameMetadata metadata = buildMetadata(current, activeSources);

        // 3. Enable all available & enabled map platform modules (reusing preloaded instances where applicable).
        for (var entry : registry.mapPlatformFactories().entrySet()) {
            String mapId = entry.getKey();
            if (!current.isMapEnabled(mapId)) {
                continue;
            }
            MapPlatformModule preloaded = preloadedMaps.remove(mapId);
            MapPlatformModule candidate = preloaded;
            if (candidate == null) {
                try {
                    candidate = entry.getValue().get();
                } catch (RuntimeException | LinkageError exception) {
                    getLogger().log(Level.WARNING, "Could not instantiate map module " + mapId, exception);
                    continue;
                }
            }
            if (!isMapAvailableSafely(candidate, env)) {
                if (preloaded != null) {
                    try {
                        preloaded.disable();
                    } catch (Throwable ignored) {
                    }
                }
                continue;
            }
            env.registerClassLoader(candidate.getClass().getClassLoader());
            try {
                candidate.enable(createMapContext(candidate.id()), metadata);
                activeMaps.add(candidate);
            } catch (Exception | LinkageError exception) {
                try {
                    candidate.disable();
                } catch (Throwable ignored) {
                }
                if (strictReload && exception instanceof Exception) {
                    throw new IllegalStateException("Could not enable map module " + candidate.displayName(), exception);
                }
                getLogger().log(Level.WARNING, "Could not enable map module " + candidate.displayName(), exception);
            }
        }

        getLogger().info("ControlMap active sources: " + formatNames(activeSourceNames())
                + " | active maps: " + formatNames(activeMaps.stream().map(MapPlatformModule::displayName).toList()));

        boolean hasWork = activeSources.stream()
                .anyMatch(s -> (s.hasRenderableLayers() && !activeMaps.isEmpty()) || s.hasBackgroundFeatures());
        if (hasWork) {
            var engineSettings = new ControlMapEngine.EngineSettings(
                    current.refreshTicks(),
                    current.fullRescanTicks(),
                    current.snapshotEntriesPerTick(),
                    current.snapshotBudgetMillis()
            );
            engine = new ControlMapEngine(getLogger(), Objects.requireNonNull(scheduler),
                    activeSources, activeMaps, metadata, engineSettings);
            engine.start();
        }
    }

    private void stopRuntime() {
        if (engine != null) {
            engine.stop();
            engine = null;
        }
        for (MapPlatformModule map : activeMaps) {
            try {
                map.disable();
            } catch (Throwable exception) {
                getLogger().log(Level.WARNING, "Error disabling map module " + map.displayName(), exception);
            }
        }
        activeMaps.clear();
        for (TerritorySourceModule source : activeSources) {
            try {
                source.disable();
            } catch (Throwable exception) {
                getLogger().log(Level.WARNING, "Error disabling source module " + source.displayName(), exception);
            }
        }
        activeSources.clear();
        if (environment != null) {
            environment.clearClassLoaders();
        }
    }

    private MapPlatformContext createMapContext(String mapId) {
        return new MapPlatformContext(
                Objects.requireNonNull(environment),
                getDataFolder().toPath().resolve("modules").resolve(mapId),
                Objects.requireNonNull(settings).localization(),
                () -> {
                    var running = engine;
                    if (running != null) {
                        running.requestRepublish();
                    }
                }
        );
    }

    static FrameMetadata buildMetadata(CoreSettings settings, List<TerritorySourceModule> sources) {
        List<LayerDescriptor> layers = new ArrayList<>();
        Map<String, IconSpec> icons = new LinkedHashMap<>();
        boolean toolbarButton = false;
        for (TerritorySourceModule source : sources) {
            layers.addAll(source.declaredLayers());
            icons.putAll(source.declaredIcons());
            toolbarButton |= source.toolbarButtonRequested();
        }
        layers.sort(Comparator.comparingInt((LayerDescriptor layer) -> groupOrder(layer.group()))
                .thenComparing(LayerDescriptor::group)
                .thenComparingInt(LayerDescriptor::sorting)
                .thenComparing(LayerDescriptor::id));
        var localization = settings.localization();
        Map<String, Map<String, String>> groupTranslations = new LinkedHashMap<>();
        for (String defaultGroup : List.of("basic", "custom", "poi", "worldguard", "warps", "shops", "banners", "skyblock")) {
            groupTranslations.put(defaultGroup, new LinkedHashMap<>(localization.translations("groups." + defaultGroup)));
        }
        localization.sectionTranslations("groups").forEach((locale, entries) ->
                entries.forEach((group, label) ->
                        groupTranslations.computeIfAbsent(group, ignored -> new LinkedHashMap<>()).put(locale, label)));
        for (LayerDescriptor layer : layers) {
            groupTranslations.computeIfAbsent(layer.group(),
                    group -> new LinkedHashMap<>(localization.translations("groups." + group)));
        }
        Map<String, Map<String, String>> immutableGroups = new LinkedHashMap<>();
        groupTranslations.forEach((group, translations) -> immutableGroups.put(group, Map.copyOf(translations)));

        Map<String, Map<String, String>> moduleTranslations = new LinkedHashMap<>();
        for (TerritorySourceModule source : sources) {
            var translations = new LinkedHashMap<>(localization.translations("modules." + source.id()));
            translations.putIfAbsent("en", source.displayName());
            moduleTranslations.put(source.id(), Map.copyOf(translations));
        }
        for (LayerDescriptor layer : layers) {
            moduleTranslations.computeIfAbsent(layer.sourceId(), sourceId -> {
                var translations = new LinkedHashMap<>(localization.translations("modules." + sourceId));
                translations.putIfAbsent("en", sourceId);
                return Map.copyOf(translations);
            });
        }

        Map<String, Map<String, String>> toolbarTranslations = Map.of(
                "layers", localization.translations("toolbar.layers"),
                "hide", localization.translations("toolbar.hide"),
                "show", localization.translations("toolbar.show"),
                "search", localization.translations("toolbar.search"),
                "search-placeholder", localization.translations("toolbar.search-placeholder"),
                "search-empty", localization.translations("toolbar.search-empty"),
                "search-all", localization.translations("toolbar.search-all"),
                "copy-tp", localization.translations("toolbar.copy-tp"),
                "copied", localization.translations("toolbar.copied")
        );
        return new FrameMetadata(layers, icons, immutableGroups, moduleTranslations, toolbarTranslations, toolbarButton);
    }

    private static int groupOrder(String group) {
        return switch (group) {
            case "basic" -> 0;
            case "custom" -> 1;
            case "poi" -> 2;
            case "worldguard" -> 3;
            case "griefprevention" -> 4;
            case "lands" -> 5;
            case "husktowns" -> 6;
            case "factions" -> 7;
            case "plotsquared" -> 8;
            case "skyblock" -> 9;
            case "warps" -> 10;
            case "shops" -> 11;
            case "banners" -> 12;
            default -> 13;
        };
    }

    private static boolean isSourceAvailableSafely(TerritorySourceModule source, ModuleEnvironment env) {
        try {
            return source.isAvailable(env);
        } catch (LinkageError error) {
            return false;
        }
    }

    private static boolean isMapAvailableSafely(MapPlatformModule map, ModuleEnvironment env) {
        try {
            return map.isAvailable(env);
        } catch (LinkageError error) {
            return false;
        }
    }

    private static String formatNames(List<String> names) {
        return names.isEmpty() ? "none" : String.join(", ", names);
    }
}
