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
import org.misqzy.controlmap.core.module.ModuleEnvironment;
import org.misqzy.controlmap.core.module.SourceContext;
import org.misqzy.controlmap.core.module.TerritorySourceModule;
import org.misqzy.controlmap.plugin.PluginScheduler.ScheduledTask;
import org.misqzy.controlmap.plugin.config.CommandMessage;
import org.misqzy.controlmap.plugin.config.CoreSettings;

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
    @Getter
    @Accessors(fluent = true)
    private volatile @Nullable ControlMapEngine engine;
    private volatile @Nullable ScheduledTask reloadTask;

    @Override
    public void onLoad() {
        environment = new BukkitModuleEnvironment(this);
        backupManager = new BackupManager(getDataFolder().toPath());
        preconfigureBackupPolicy(getDataFolder().toPath(), backupManager);
        backupManager.backupUpgradeIfNeeded(environment.pluginVersion(), getLogger());
        registry.discoverServices(getClassLoader(), getLogger());
        ControlMapAPI.bind(registry, this, this::requestImmediateRefresh, this::requestFullRescan);

        try {
            settings = CoreSettings.load(getDataFolder().toPath(), backupManager, getLogger());
        } catch (IOException | InvalidConfigurationException | IllegalArgumentException exception) {
            getLogger().log(Level.SEVERE, "Could not load ControlMap configuration", exception);
            return;
        }

        // Allow sources that require early onLoad hooks (e.g. WorldGuard custom flag registration) to initialize.
        for (TerritorySourceModule source : registry.createSources()) {
            if (!settings.isSourceEnabled(source.id())) {
                continue;
            }
            try {
                source.onLoad(environment);
            } catch (LinkageError ignored) {
                // Target source plugin is not installed on this server.
            } catch (RuntimeException exception) {
                getLogger().log(Level.WARNING, "Could not preload source module " + source.displayName(), exception);
            }
        }

        // Allow map platforms that require early onLoad hooks (e.g. BlueMap web asset registration) to initialize.
        for (MapPlatformModule map : registry.createMapPlatforms()) {
            if (!settings.isMapEnabled(map.id())) {
                continue;
            }
            try {
                map.onLoad(createMapContext(map.id()));
                preloadedMaps.put(map.id(), map);
            } catch (LinkageError ignored) {
                // Target map plugin is not installed on this server.
            } catch (RuntimeException exception) {
                getLogger().log(Level.WARNING, "Could not preload map module " + map.displayName(), exception);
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
    }

    @Override
    public void onDisable() {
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
        if (!reloading.compareAndSet(true, false) || !isEnabled()) {
            return;
        }
        reloadTask = null;
        CommandMessage result = CommandMessage.RELOAD_FAILED;
        if (failure != null) {
            getLogger().log(Level.WARNING, "Could not reload ControlMap configuration", failure);
            if (pendingRegistryRefresh.getAndSet(false)) {
                onRegistryChanged();
            }
        } else {
            pendingRegistryRefresh.set(false);
            CoreSettings previous = settings;
            try {
                stopRuntime();
                settings = updated;
                startRuntime(true);
                result = CommandMessage.RELOAD_SUCCESS;
            } catch (RuntimeException exception) {
                getLogger().log(Level.WARNING, "Could not apply reloaded ControlMap configuration", exception);
                stopRuntime();
                settings = previous;
                try {
                    startRuntime(false);
                } catch (RuntimeException rollbackException) {
                    getLogger().log(Level.SEVERE, "Could not restore previous ControlMap configuration", rollbackException);
                }
            }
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
                                    .replace("{path}", manager.relativeDisplay(finalSummary.directory()));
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
            } catch (RuntimeException ignored) {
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
            } catch (RuntimeException ignored) {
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
            } catch (RuntimeException ignored) {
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
        return activeMaps.stream()
                .map(map -> map.displayName() + (map.isReady() ? "" : " (waiting)"))
                .toList();
    }

    List<String> debugCompletions() {
        return activeSources.stream()
                .flatMap(source -> source.debugCompletions().stream())
                .toList();
    }

    Optional<DebugInfo> inspectDebug(String query) {
        for (TerritorySourceModule source : activeSources) {
            Optional<DebugInfo> info = source.inspectDebug(query);
            if (info.isPresent()) {
                return info;
            }
        }
        return Optional.empty();
    }

    private void startRuntime(boolean strictReload) {
        CoreSettings current = Objects.requireNonNull(settings);
        BukkitModuleEnvironment env = Objects.requireNonNull(environment);
        Path modulesRoot = getDataFolder().toPath().resolve("modules");

        // 1. Enable all available & enabled territory source modules.
        for (TerritorySourceModule source : registry.createSources()) {
            if (!current.isSourceEnabled(source.id())) {
                continue;
            }
            if (!isSourceAvailableSafely(source, env)) {
                continue;
            }
            env.registerClassLoader(source.getClass().getClassLoader());
            var context = new SourceContext(env, modulesRoot.resolve(source.id()),
                    current.localization(), current.ignoredWorlds(), this::requestImmediateRefresh);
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
            MapPlatformModule candidate = preloadedMaps.remove(mapId);
            if (candidate == null) {
                try {
                    candidate = entry.getValue().get();
                } catch (RuntimeException | LinkageError exception) {
                    getLogger().log(Level.WARNING, "Could not instantiate map module " + mapId, exception);
                    continue;
                }
            }
            if (!isMapAvailableSafely(candidate, env)) {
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
                "search-empty", localization.translations("toolbar.search-empty")
        );
        return new FrameMetadata(layers, icons, immutableGroups, moduleTranslations, toolbarTranslations, toolbarButton);
    }

    private static int groupOrder(String group) {
        return switch (group) {
            case "basic" -> 0;
            case "custom" -> 1;
            case "poi" -> 2;
            case "worldguard" -> 3;
            case "skyblock" -> 4;
            case "warps" -> 5;
            case "shops" -> 6;
            case "banners" -> 7;
            default -> 8;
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
