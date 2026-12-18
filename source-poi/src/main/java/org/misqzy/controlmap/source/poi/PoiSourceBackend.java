package org.misqzy.controlmap.source.poi;

import java.io.IOException;
import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.model.IconSpec;
import org.misqzy.controlmap.core.model.LayerDescriptor;
import org.misqzy.controlmap.core.model.WorldRef;
import org.misqzy.controlmap.core.module.CaptureSession;
import org.misqzy.controlmap.core.module.CapturedData;
import org.misqzy.controlmap.core.module.DebugInfo;
import org.misqzy.controlmap.core.module.MarkerTransferCapable;
import org.misqzy.controlmap.core.module.SourceContext;
import org.misqzy.controlmap.core.module.SourceRenderResult;
import org.misqzy.controlmap.core.util.AsyncFileWriter;
import org.misqzy.controlmap.source.poi.config.PoiJsonCodec;
import org.misqzy.controlmap.source.poi.config.PoiMarkerStore;
import org.misqzy.controlmap.source.poi.config.PoiSettings;
import org.misqzy.controlmap.source.poi.config.PoiStorage;
import org.misqzy.controlmap.source.poi.config.RemoteSqlPoiStorage;
import org.misqzy.controlmap.source.poi.config.SqlitePoiStorage;
import org.misqzy.controlmap.source.poi.event.PoiCreateEvent;
import org.misqzy.controlmap.source.poi.event.PoiDeleteEvent;
import org.misqzy.controlmap.source.poi.event.PoiMoveEvent;
import org.misqzy.controlmap.source.poi.event.PoiPreCreateEvent;
import org.misqzy.controlmap.source.poi.event.PoiPreMoveEvent;
import org.misqzy.controlmap.source.poi.model.PoiMarker;
import org.misqzy.controlmap.source.poi.model.PoiRegistry;
import org.misqzy.controlmap.source.poi.model.PoiType;
import org.misqzy.controlmap.source.poi.render.PoiFrameRenderer;

final class PoiSourceBackend implements PoiCommandService.PoiCommandContext {
    private static final @Nullable Method TELEPORT_ASYNC_METHOD = optionalPlayerMethod("teleportAsync", Location.class);
    private static final @Nullable Method PLAYER_LOCALE_METHOD = optionalPlayerMethod("locale");

    private final PoiRegistry registry = new PoiRegistry();
    private final AtomicBoolean dirty = new AtomicBoolean(true);
    private final Object saveLock = new Object();

    private volatile @Nullable SourceContext context;
    private volatile @Nullable PoiSettings settings;
    private volatile @Nullable PoiMarkerStore storage;
    private volatile @Nullable AsyncFileWriter fileWriter;
    private volatile @Nullable PoiFrameRenderer renderer;
    private volatile @Nullable PoiEconomyBridge economy;
    private volatile PoiPermissions.RegisteredPermissions registeredPermissions = PoiPermissions.RegisteredPermissions.EMPTY;
    private volatile boolean active;

    void enable(SourceContext context) throws Exception {
        this.context = context;
        PoiSettings loadedSettings = PoiSettings.load(
                context.moduleDirectory(),
                context.localization(),
                context.ignoredWorlds(),
                context.environment().backupManager(),
                context.environment().logger());
        this.settings = loadedSettings;
        PoiMarkerStore store = openStore(context, loadedSettings);
        List<PoiMarker> loadedMarkers;
        try {
            loadedMarkers = store.load();
        } catch (IOException exception) {
            if (!(store instanceof PoiStorage)) {
                context.environment().logger().log(Level.WARNING,
                        "Could not connect to POI storage (" + store.displayTarget() + "); falling back to pois.yaml",
                        exception);
                store = new PoiStorage(
                        context.moduleDirectory(),
                        context.environment().backupManager(),
                        context.environment().logger());
                loadedMarkers = store.load();
            } else {
                throw exception;
            }
        }
        this.storage = store;
        this.fileWriter = new AsyncFileWriter("POI", context.environment().logger());
        this.registry.load(loadedMarkers);
        this.renderer = new PoiFrameRenderer(loadedSettings);
        this.economy = PoiEconomyBridge.open(context.environment().logger());

        JavaPlugin plugin = (JavaPlugin) context.environment().pluginHandle();
        this.registeredPermissions = PoiPermissions.registerDynamicPermissions(
                plugin.getServer().getPluginManager(), loadedSettings);

        PluginCommand poiCommand = plugin.getCommand("poi");
        if (poiCommand != null) {
            var handler = new PoiCommandHandler(this, context.environment().logger());
            poiCommand.setExecutor(handler);
            poiCommand.setTabCompleter(handler);
        }

        dirty.set(true);
        active = true;
    }

    void disable() {
        active = false;
        AsyncFileWriter writer = fileWriter;
        fileWriter = null;
        if (writer != null) {
            writer.flushAndClose();
        }
        SourceContext ctx = context;
        context = null;
        if (ctx != null) {
            JavaPlugin plugin = (JavaPlugin) ctx.environment().pluginHandle();
            PoiPermissions.unregisterDynamicPermissions(
                    plugin.getServer().getPluginManager(), registeredPermissions);
            registeredPermissions = PoiPermissions.RegisteredPermissions.EMPTY;
            PluginCommand poiCommand = plugin.getCommand("poi");
            if (poiCommand != null) {
                poiCommand.setExecutor(null);
                poiCommand.setTabCompleter(null);
            }
        }
        PoiMarkerStore activeStore = storage;
        storage = null;
        if (activeStore != null) {
            activeStore.close();
        }
        settings = null;
        renderer = null;
        economy = null;
    }

    @Override
    public boolean isActive() {
        return active;
    }

    boolean hasRenderableLayers() {
        PoiFrameRenderer current = renderer;
        return current != null && !current.declaredLayers().isEmpty();
    }

    List<LayerDescriptor> declaredLayers() {
        PoiFrameRenderer current = renderer;
        return current == null ? List.of() : current.declaredLayers();
    }

    Map<String, IconSpec> declaredIcons() {
        PoiFrameRenderer current = renderer;
        return current == null ? Map.of() : current.declaredIcons();
    }

    boolean toolbarButtonRequested() {
        PoiSettings current = settings;
        return current != null && current.toolbarButton();
    }

    void requestFullRescan() {
        dirty.set(true);
    }

    String exportJson() {
        return PoiJsonCodec.encode(registry.all());
    }

    MarkerTransferCapable.ImportReport importJson(String json, boolean replaceExisting) {
        PoiJsonCodec.ParseResult parsed = PoiJsonCodec.decode(json);
        MarkerTransferCapable.ImportReport report = registry.mergeAll(
                parsed.markers(), replaceExisting, parsed.invalidEntries());
        if (report.totalApplied() > 0) {
            persistAndPublish();
        }
        return report;
    }

    @Nullable CaptureSession beginCapture(boolean includeMapData, boolean fullDue) {
        if (!includeMapData || renderer == null) {
            return null;
        }
        if (!dirty.getAndSet(false) && !fullDue) {
            return null;
        }
        List<PoiMarker> snapshot = registry.all();
        return new PoiCaptureSession(snapshot, fullDue);
    }

    SourceRenderResult processCapture(CapturedData captured) {
        PoiFrameRenderer currentRenderer = renderer;
        if (currentRenderer == null) {
            return new SourceRenderResult(Map.of(), 0, 0);
        }
        var poiCaptured = (PoiCapturedData) captured;
        var worlds = currentRenderer.render(poiCaptured.markers());
        return new SourceRenderResult(worlds, poiCaptured.markers().size(), poiCaptured.markers().size());
    }

    List<String> debugCompletions() {
        return registry.all().stream().map(PoiMarker::id).sorted().toList();
    }

    Optional<DebugInfo> inspectDebug(String query) {
        PoiSettings currentSettings = settings;
        if (currentSettings == null) {
            return Optional.empty();
        }
        PoiMarker marker = registry.find(query).orElse(null);
        if (marker == null) {
            return Optional.empty();
        }
        PoiType type = currentSettings.findType(marker.typeId()).orElse(null);
        var details = new LinkedHashMap<String, String>();
        details.put("type", marker.typeId());
        details.put("name", type != null ? marker.effectiveDefaultName(type) : marker.id());
        details.put("owner", marker.ownerName());
        details.put("world", marker.worldName());
        details.put("coords", PoiMarker.formatCoord(marker.x()) + ", "
                + PoiMarker.formatCoord(marker.y()) + ", " + PoiMarker.formatCoord(marker.z()));
        details.put("icon", marker.iconId());
        boolean allowed = type != null
                && !currentSettings.ignoredWorlds().contains(marker.worldName().toLowerCase(java.util.Locale.ROOT))
                && type.isWorldAllowed(marker.worldName());
        details.put("visible", Boolean.toString(allowed));
        return Optional.of(new DebugInfo(marker.id(), PoiSourceModule.ID, details));
    }

    @Override
    public PoiSettings settings() {
        PoiSettings current = settings;
        if (current == null) {
            throw new IllegalStateException("POI module is not enabled");
        }
        return current;
    }

    @Override
    public PoiRegistry registry() {
        return registry;
    }

    @Override
    public void send(CommandSender sender, String message) {
        SourceContext ctx = context;
        if (ctx != null) {
            ctx.environment().sendMessage(sender, message);
        }
    }

    @Override
    public void persistAndPublish() {
        if (!active) {
            return;
        }
        dirty.set(true);
        SourceContext ctx = context;
        PoiMarkerStore store = storage;
        AsyncFileWriter writer = fileWriter;
        if (ctx == null || store == null || writer == null) {
            return;
        }
        List<PoiMarker> snapshot = registry.all();
        var env = ctx.environment();
        writer.submitLatest(() -> {
            synchronized (saveLock) {
                try {
                    store.save(snapshot);
                } catch (IOException exception) {
                    env.logger().log(Level.WARNING, "Could not save POI markers to " + store.displayTarget(), exception);
                }
            }
        });
        env.requestRefresh();
    }

    private static PoiMarkerStore openStore(SourceContext context, PoiSettings loadedSettings) {
        String effective = "auto".equals(loadedSettings.storageBackend())
                ? context.database().type()
                : loadedSettings.storageBackend();
        if ("mysql".equals(effective) || "mariadb".equals(effective)) {
            var db = context.database().isRemoteSql()
                    ? context.database()
                    : new org.misqzy.controlmap.core.config.DatabaseSettings(
                            effective, context.database().host(), context.database().port(),
                            context.database().database(), context.database().username(),
                            context.database().password(), context.database().useSsl(),
                            context.database().tablePrefix(), context.database().parameters());
            if (db.isRemoteDriverAvailable()) {
                return new RemoteSqlPoiStorage(
                        context.moduleDirectory(),
                        db,
                        context.environment().backupManager(),
                        context.environment().logger());
            }
            context.environment().logger().warning(
                    "POI storage is configured as '" + effective + "', but no MariaDB/MySQL JDBC driver is available; falling back to pois.yaml.");
        }
        if ("sqlite".equals(effective)) {
            if (SqlitePoiStorage.isDriverAvailable()) {
                return new SqlitePoiStorage(
                        context.moduleDirectory(),
                        context.environment().backupManager(),
                        context.environment().logger());
            }
            context.environment().logger().warning(
                    "POI storage is configured as 'sqlite', but org.sqlite.JDBC is not present on the server; falling back to pois.yaml.");
        }
        return new PoiStorage(
                context.moduleDirectory(),
                context.environment().backupManager(),
                context.environment().logger());
    }

    @Override
    public @Nullable WorldRef findWorld(String name) {
        World world = Bukkit.getWorld(name);
        if (world == null) {
            for (World candidate : Bukkit.getWorlds()) {
                if (candidate.getName().equalsIgnoreCase(name)) {
                    world = candidate;
                    break;
                }
            }
        }
        return world == null ? null : new WorldRef(world.getUID(), world.getName());
    }

    @Override
    public @Nullable WorldRef findWorld(UUID uuid, String name) {
        World byId = Bukkit.getWorld(uuid);
        if (byId != null) {
            return new WorldRef(byId.getUID(), byId.getName());
        }
        return findWorld(name);
    }

    @Override
    public boolean teleport(Player player, UUID worldUuid, String worldName, double x, double y, double z) {
        return teleportAsync(player, worldUuid, worldName, x, y, z).getNow(Boolean.FALSE);
    }

    @Override
    public CompletableFuture<Boolean> teleportAsync(Player player, UUID worldUuid, String worldName,
                                                    double x, double y, double z) {
        World world = Bukkit.getWorld(worldUuid);
        if (world == null) {
            world = Bukkit.getWorld(worldName);
        }
        if (world == null) {
            return CompletableFuture.completedFuture(false);
        }
        Location target = new Location(world, x, y, z, player.getLocation().getYaw(), player.getLocation().getPitch());
        if (TELEPORT_ASYNC_METHOD != null) {
            try {
                Object result = TELEPORT_ASYNC_METHOD.invoke(player, target);
                if (result instanceof CompletableFuture<?> future) {
                    return future.handle((value, error) -> error == null && Boolean.TRUE.equals(value));
                }
                return CompletableFuture.completedFuture(true);
            } catch (ReflectiveOperationException exception) {
                SourceContext ctx = context;
                if (ctx != null) {
                    ctx.environment().logger().log(Level.WARNING, "Could not invoke async teleport for POI", exception);
                }
                return CompletableFuture.completedFuture(false);
            }
        }
        return CompletableFuture.completedFuture(player.teleport(target));
    }

    @Override
    public boolean isEconomyAvailable() {
        PoiEconomyBridge econ = economy;
        return econ != null && econ.isAvailable();
    }

    @Override
    public boolean hasFunds(Player player, double amount) {
        PoiEconomyBridge econ = economy;
        return econ == null || !econ.isAvailable() || econ.has(player, amount);
    }

    @Override
    public boolean chargePlayer(Player player, double amount) {
        PoiEconomyBridge econ = economy;
        return econ == null || !econ.isAvailable() || econ.withdraw(player, amount);
    }

    @Override
    public void refundPlayer(Player player, double amount) {
        PoiEconomyBridge econ = economy;
        if (econ != null && econ.isAvailable()) {
            econ.deposit(player, amount);
        }
    }

    @Override
    public String formatMoney(double amount) {
        PoiEconomyBridge econ = economy;
        return econ != null && econ.isAvailable()
                ? econ.format(amount)
                : PoiCommandService.PoiCommandContext.super.formatMoney(amount);
    }

    @Override
    public boolean canPlaceAt(Player player, UUID worldUuid, String worldName, double x, double y, double z) {
        World world = Bukkit.getWorld(worldUuid);
        if (world == null) {
            world = Bukkit.getWorld(worldName);
        }
        if (world == null) {
            return true;
        }
        return PoiProtectionBridge.canBuild(player, new Location(world, x, y, z));
    }

    @Override
    public @Nullable String firePreCreate(CommandSender actor, PoiType type, UUID worldUuid, String worldName,
                                          double x, double y, double z, @Nullable String customName,
                                          @Nullable String description, @Nullable String iconId) {
        var event = new PoiPreCreateEvent(actor, type, worldUuid, worldName, x, y, z, customName, description, iconId);
        callEventSafely(event);
        if (!event.isCancelled()) {
            return null;
        }
        String reason = event.cancelReason();
        return reason != null ? reason : "";
    }

    @Override
    public void fireCreated(CommandSender actor, PoiMarker marker, PoiType type) {
        callEventSafely(new PoiCreateEvent(actor, marker, type));
    }

    @Override
    public @Nullable String firePreMove(CommandSender actor, PoiMarker marker, UUID targetWorldUuid,
                                        String targetWorldName, double x, double y, double z) {
        var event = new PoiPreMoveEvent(actor, marker, targetWorldUuid, targetWorldName, x, y, z);
        callEventSafely(event);
        if (!event.isCancelled()) {
            return null;
        }
        String reason = event.cancelReason();
        return reason != null ? reason : "";
    }

    @Override
    public void fireMoved(CommandSender actor, PoiMarker previous, PoiMarker updated) {
        callEventSafely(new PoiMoveEvent(actor, previous, updated));
    }

    @Override
    public void fireDeleted(CommandSender actor, PoiMarker marker) {
        callEventSafely(new PoiDeleteEvent(actor, marker));
    }

    private void callEventSafely(org.bukkit.event.Event event) {
        try {
            Bukkit.getPluginManager().callEvent(event);
        } catch (RuntimeException exception) {
            SourceContext ctx = context;
            if (ctx != null) {
                ctx.environment().logger().log(Level.WARNING, "Listener threw exception handling " + event.getEventName(), exception);
            }
        }
    }

    @Override
    public String dialogText(String key, String fallback) {
        SourceContext ctx = context;
        return ctx != null ? ctx.localization().text("poi.dialog." + key, fallback) : fallback;
    }

    @Override
    public String dialogText(Player player, String key, String fallback) {
        SourceContext ctx = context;
        if (ctx == null) {
            return fallback;
        }
        String fullKey = "poi.dialog." + key;
        Map<String, String> all = ctx.localization().translations(fullKey);
        if (!all.isEmpty()) {
            String rawLocale = readPlayerLocale(player);
            if (rawLocale != null && !rawLocale.isBlank()) {
                String normalized = rawLocale.toLowerCase(java.util.Locale.ROOT).replace('-', '_');
                String exact = all.get(normalized);
                if (exact != null && !exact.isBlank()) {
                    return exact;
                }
                int sep = normalized.indexOf('_');
                if (sep > 0) {
                    String lang = normalized.substring(0, sep);
                    String byLang = all.get(lang);
                    if (byLang != null && !byLang.isBlank()) {
                        return byLang;
                    }
                }
            }
        }
        return ctx.localization().text(fullKey, fallback);
    }

    @Override
    public String playerLocale(Player player) {
        String loc = readPlayerLocale(player);
        return loc == null ? "" : loc;
    }

    private static @Nullable Method optionalPlayerMethod(String name, Class<?>... params) {
        try {
            return Player.class.getMethod(name, params);
        } catch (NoSuchMethodException ignored) {
            return null;
        }
    }

    @SuppressWarnings("deprecation")
    private static @Nullable String readPlayerLocale(Player player) {
        if (PLAYER_LOCALE_METHOD != null) {
            try {
                Object loc = PLAYER_LOCALE_METHOD.invoke(player);
                if (loc instanceof java.util.Locale javaLocale) {
                    return javaLocale.toString();
                }
            } catch (ReflectiveOperationException ignored) {
            }
        }
        try {
            return player.getLocale();
        } catch (Throwable ignored) {
            return null;
        }
    }

    private record PoiCapturedData(List<PoiMarker> markers, boolean full) implements CapturedData {
        @Override
        public int scannedEntities() {
            return markers.size();
        }
    }

    private record PoiCaptureSession(List<PoiMarker> markers, boolean full) implements CaptureSession {
        @Override
        public boolean advance(int maxEntries, long deadlineNanos) {
            return true;
        }

        @Override
        public CapturedData finish() {
            return new PoiCapturedData(markers, full);
        }
    }
}
