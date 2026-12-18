package org.misqzy.controlmap.source.warps;

import static org.misqzy.controlmap.core.util.ReflectiveAccess.invokeNoArg;
import static org.misqzy.controlmap.core.util.ReflectiveAccess.numberOrZero;
import static org.misqzy.controlmap.core.util.ReflectiveAccess.stringOrNull;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.server.ServerCommandEvent;
import org.bukkit.plugin.Plugin;
import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.model.IconSpec;
import org.misqzy.controlmap.core.model.LayerDescriptor;
import org.misqzy.controlmap.core.model.WorldRef;
import org.misqzy.controlmap.core.module.CaptureSession;
import org.misqzy.controlmap.core.module.CapturedData;
import org.misqzy.controlmap.core.module.DebugInfo;
import org.misqzy.controlmap.core.module.SlicedCaptureSession;
import org.misqzy.controlmap.core.module.SourceContext;
import org.misqzy.controlmap.core.module.SourceRenderResult;

/**
 * Reflectively reads public server warps from EssentialsX (time-sliced on main thread),
 * HuskHomes (non-blocking async CompletableFuture + native events), and CMI (time-sliced).
 */
final class WarpsSourceBackend implements Listener {
    private static final long COMMAND_DEBOUNCE_NANOS = 500_000_000L;

    private final AtomicBoolean dirty = new AtomicBoolean(true);
    private final AtomicBoolean huskHomesInFlight = new AtomicBoolean();
    private final AtomicBoolean huskHomesPendingRescan = new AtomicBoolean();
    private final AtomicLong lastCommandTriggerNanos = new AtomicLong();
    private volatile List<WarpSnapshot> cachedHuskHomesWarps = List.of();
    private volatile @Nullable SourceContext context;
    private volatile @Nullable WarpsSettings settings;
    private volatile @Nullable WarpsFrameRenderer renderer;
    private volatile List<WarpSnapshot> lastCaptured = List.of();
    private volatile boolean active;

    void enable(SourceContext context) throws Exception {
        this.context = context;
        WarpsSettings loaded = WarpsSettings.load(
                context.moduleDirectory(),
                context.localization(),
                context.ignoredWorlds(),
                context.environment().backupManager(),
                context.environment().logger());
        this.settings = loaded;
        this.renderer = new WarpsFrameRenderer(loaded);
        if (context.environment().pluginHandle() instanceof Plugin plugin) {
            Bukkit.getPluginManager().registerEvents(this, plugin);
            registerOptionalProviderEvents(plugin, context.environment().logger());
        }
        this.dirty.set(true);
        this.active = true;
    }

    void disable() {
        active = false;
        HandlerList.unregisterAll(this);
        cachedHuskHomesWarps = List.of();
        huskHomesInFlight.set(false);
        huskHomesPendingRescan.set(false);
        settings = null;
        renderer = null;
        lastCaptured = List.of();
        context = null;
    }

    boolean isActive() {
        return active;
    }

    boolean hasRenderableLayers() {
        return renderer != null && !renderer.declaredLayers().isEmpty();
    }

    List<LayerDescriptor> declaredLayers() {
        return renderer == null ? List.of() : renderer.declaredLayers();
    }

    Map<String, IconSpec> declaredIcons() {
        return renderer == null ? Map.of() : renderer.declaredIcons();
    }

    boolean toolbarButtonRequested() {
        return settings != null && settings.toolbarButton();
    }

    void requestFullRescan() {
        dirty.set(true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerCommand(PlayerCommandPreprocessEvent event) {
        if (isWarpMutationCommand(event.getMessage())) {
            triggerDebouncedCommandRefresh();
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onServerCommand(ServerCommandEvent event) {
        if (isWarpMutationCommand(event.getCommand())) {
            triggerRefresh();
        }
    }

    private void triggerDebouncedCommandRefresh() {
        long now = System.nanoTime();
        long prev = lastCommandTriggerNanos.get();
        if (now - prev < COMMAND_DEBOUNCE_NANOS || !lastCommandTriggerNanos.compareAndSet(prev, now)) {
            return;
        }
        triggerRefresh();
    }

    private void triggerRefresh() {
        dirty.set(true);
        var ctx = context;
        if (ctx != null) {
            ctx.requestRefresh().run();
        }
    }

    static boolean isWarpMutationCommand(String rawCommand) {
        if (rawCommand == null || rawCommand.isBlank()) {
            return false;
        }
        String trimmed = rawCommand.strip().toLowerCase(Locale.ROOT);
        if (trimmed.startsWith("/")) {
            trimmed = trimmed.substring(1);
        }
        String[] parts = trimmed.split("\\s+");
        if (parts.length == 0) {
            return false;
        }
        String root = parts[0];
        int colon = root.indexOf(':');
        if (colon >= 0) {
            root = root.substring(colon + 1);
        }
        if (root.equals("cmi") && parts.length >= 2) {
            root = parts[1];
            if (parts.length < 3) {
                return false;
            }
        } else if (parts.length < 2) {
            return false;
        }
        return switch (root) {
            case "setwarp", "esetwarp", "delwarp", "edelwarp", "remwarp", "rmwarp",
                 "editwarp", "createwarp", "deletewarp", "removewarp" -> true;
            default -> false;
        };
    }

    private record EssentialsWarpTask(Object warpsObj, Method getWarp, String name) {}

    private record CmiWarpTask(@Nullable String key, Object cmiWarp) {}

    @Nullable CaptureSession beginCapture(boolean includeMapData, boolean fullDue) {
        if (!includeMapData || renderer == null) {
            return null;
        }
        if (!dirty.getAndSet(false) && !fullDue) {
            return null;
        }
        Logger logger = context != null ? context.environment().logger() : Logger.getLogger("ControlMap-Warps");
        Map<String, WorldRef> worldSnapshot = snapshotWorlds();
        triggerAsyncHuskHomesRefresh(worldSnapshot, logger);

        List<Object> workItems = new ArrayList<>();
        collectRawEssentialsWarps(workItems, logger);
        workItems.addAll(cachedHuskHomesWarps);
        collectRawCmiWarps(workItems, logger);
        return new SlicedCaptureSession<>(workItems, item -> {
            if (item instanceof WarpSnapshot ready) {
                return ready;
            }
            if (item instanceof EssentialsWarpTask essTask) {
                return mapEssentialsWarp(essTask, worldSnapshot);
            }
            if (item instanceof CmiWarpTask cmiTask) {
                return mapCmiWarp(cmiTask.key(), cmiTask.cmiWarp());
            }
            return null;
        }, fullDue);
    }

    @SuppressWarnings("unchecked")
    SourceRenderResult processCapture(CapturedData captured) {
        if (renderer == null) {
            return new SourceRenderResult(Map.of(), 0, 0);
        }
        var data = (SlicedCaptureSession.ListCapturedData<WarpSnapshot>) captured;
        Map<String, WarpSnapshot> deduplicated = new LinkedHashMap<>();
        for (WarpSnapshot warp : data.items()) {
            deduplicated.putIfAbsent(warp.name().toLowerCase(Locale.ROOT), warp);
        }
        List<WarpSnapshot> warps = List.copyOf(deduplicated.values());
        lastCaptured = warps;
        var worlds = renderer.render(warps);
        return new SourceRenderResult(worlds, warps.size(), warps.size());
    }

    List<String> debugCompletions() {
        return lastCaptured.stream().map(WarpSnapshot::name).sorted().toList();
    }

    Optional<DebugInfo> inspectDebug(String query) {
        for (WarpSnapshot warp : lastCaptured) {
            if (warp.name().equalsIgnoreCase(query)) {
                var details = new LinkedHashMap<String, String>();
                details.put("provider", warp.provider());
                details.put("world", warp.world().name());
                details.put("coords", Math.round(warp.x()) + ", " + Math.round(warp.y()) + ", " + Math.round(warp.z()));
                if (warp.description() != null) {
                    details.put("description", warp.description());
                }
                return Optional.of(new DebugInfo(warp.name(), WarpsSourceModule.ID, details));
            }
        }
        return Optional.empty();
    }

    private static Map<String, WorldRef> snapshotWorlds() {
        Map<String, WorldRef> worlds = new LinkedHashMap<>();
        for (World world : Bukkit.getWorlds()) {
            worlds.put(world.getName().toLowerCase(Locale.ROOT), new WorldRef(world.getUID(), world.getName()));
        }
        return Map.copyOf(worlds);
    }

    private void registerOptionalProviderEvents(Plugin plugin, Logger logger) {
        if (Bukkit.getPluginManager().isPluginEnabled("HuskHomes")) {
            for (String eventClassName : List.of(
                    "net.william278.huskhomes.event.WarpCreateEvent",
                    "net.william278.huskhomes.event.WarpDeleteEvent",
                    "net.william278.huskhomes.event.WarpEditEvent",
                    "net.william278.huskhomes.event.DeleteAllWarpsEvent"
            )) {
                registerDynamicEvent(plugin, eventClassName, event -> triggerRefresh(), logger);
            }
        }
        if (Bukkit.getPluginManager().isPluginEnabled("Essentials")) {
            registerDynamicEvent(plugin, "net.ess3.api.events.WarpModifyEvent", event -> triggerRefresh(), logger);
        }
        if (Bukkit.getPluginManager().isPluginEnabled("CMI")) {
            for (String eventClassName : List.of(
                    "com.Zrips.CMI.events.CMIWarpCreateEvent",
                    "com.Zrips.CMI.events.CMIWarpRemoveEvent"
            )) {
                registerDynamicEvent(plugin, eventClassName, event -> triggerRefresh(), logger);
            }
        }
    }

    @SuppressWarnings("unchecked")
    private void registerDynamicEvent(Plugin plugin, String eventClassName,
                                      java.util.function.Consumer<Event> handler, Logger logger) {
        try {
            Class<?> rawClass = Class.forName(eventClassName);
            if (!Event.class.isAssignableFrom(rawClass)) {
                return;
            }
            Class<? extends Event> eventClass = (Class<? extends Event>) rawClass;
            Bukkit.getPluginManager().registerEvent(eventClass, this, EventPriority.MONITOR,
                    (listener, event) -> {
                        if (eventClass.isInstance(event)) {
                            handler.accept(event);
                        }
                    }, plugin, true);
        } catch (Throwable failure) {
            logger.log(Level.FINE, "Could not bind dynamic event " + eventClassName, failure);
        }
    }

    /**
     * Collects EssentialsX warp handles for time-sliced main-thread capture (thread-safe on Bukkit/Paper/Folia).
     */
    private void collectRawEssentialsWarps(List<Object> out, Logger logger) {
        Plugin ess = Bukkit.getPluginManager().getPlugin("Essentials");
        if (ess == null || !ess.isEnabled()) {
            return;
        }
        try {
            Object warpsObj = ess.getClass().getMethod("getWarps").invoke(ess);
            if (warpsObj == null) {
                return;
            }
            Object listObj = warpsObj.getClass().getMethod("getList").invoke(warpsObj);
            if (!(listObj instanceof Collection<?> names)) {
                return;
            }
            Method getWarp = warpsObj.getClass().getMethod("getWarp", String.class);
            for (Object rawName : names) {
                if (rawName instanceof String name && !name.isBlank()) {
                    out.add(new EssentialsWarpTask(warpsObj, getWarp, name));
                }
            }
        } catch (Throwable failure) {
            logger.log(Level.FINE, "Could not read EssentialsX warp list", failure);
        }
    }

    private static @Nullable WarpSnapshot mapEssentialsWarp(EssentialsWarpTask task, Map<String, WorldRef> worldsByName) {
        try {
            Object locObj = task.getWarp().invoke(task.warpsObj(), task.name());
            if (locObj instanceof Location loc && loc.getWorld() != null
                    && Double.isFinite(loc.getX()) && Double.isFinite(loc.getY()) && Double.isFinite(loc.getZ())) {
                String cleanName = stripColor(task.name());
                if (cleanName.isBlank()) {
                    return null;
                }
                World world = loc.getWorld();
                WorldRef ref = worldsByName.getOrDefault(
                        world.getName().toLowerCase(Locale.ROOT),
                        new WorldRef(world.getUID(), world.getName()));
                return new WarpSnapshot(cleanName, "EssentialsX", ref,
                        loc.getX(), loc.getY(), loc.getZ(), null);
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    /**
     * Never blocks the main server thread: triggers a non-blocking async HuskHomes warp refresh
     * and preserves any concurrent mutation via {@code huskHomesPendingRescan}.
     */
    private void triggerAsyncHuskHomesRefresh(Map<String, WorldRef> worldSnapshot, Logger logger) {
        Plugin hh = Bukkit.getPluginManager().getPlugin("HuskHomes");
        if (hh == null || !hh.isEnabled()) {
            return;
        }
        if (!huskHomesInFlight.compareAndSet(false, true)) {
            huskHomesPendingRescan.set(true);
            return;
        }
        huskHomesPendingRescan.set(false);
        try {
            Class<?> apiClass = Class.forName("net.william278.huskhomes.api.HuskHomesAPI");
            Object api = apiClass.getMethod("getInstance").invoke(null);
            String localServer = resolveHuskHomesLocalServer(api);
            Object futureObj = apiClass.getMethod("getWarps").invoke(api);
            if (futureObj instanceof CompletableFuture<?> future) {
                future.whenComplete((result, error) -> {
                    boolean changed = false;
                    if (error != null) {
                        if (active) {
                            logger.log(Level.WARNING, "HuskHomes getWarps() failed", error);
                        }
                    } else if (active && result instanceof Collection<?> warps) {
                        List<WarpSnapshot> parsed = parseHuskHomesWarps(warps, worldSnapshot, localServer);
                        if (!parsed.equals(cachedHuskHomesWarps)) {
                            cachedHuskHomesWarps = parsed;
                            changed = true;
                        }
                    }
                    huskHomesInFlight.set(false);
                    if (active && (changed || huskHomesPendingRescan.getAndSet(false))) {
                        triggerRefresh();
                    }
                });
            } else {
                boolean changed = false;
                if (futureObj instanceof Collection<?> warps) {
                    List<WarpSnapshot> parsed = parseHuskHomesWarps(warps, worldSnapshot, localServer);
                    if (!parsed.equals(cachedHuskHomesWarps)) {
                        cachedHuskHomesWarps = parsed;
                        changed = true;
                    }
                }
                huskHomesInFlight.set(false);
                if (active && (changed || huskHomesPendingRescan.getAndSet(false))) {
                    triggerRefresh();
                }
            }
        } catch (Throwable failure) {
            huskHomesInFlight.set(false);
            logger.log(Level.FINE, "Could not query HuskHomes warps", failure);
        }
    }

    private static @Nullable String resolveHuskHomesLocalServer(@Nullable Object api) {
        if (api == null) {
            return null;
        }
        String direct = stringOrNull(invokeNoArg(api, "getServer"));
        if (direct != null && !direct.isBlank()) {
            return direct;
        }
        Object pluginObj = invokeNoArg(api, "getPlugin");
        if (pluginObj != null) {
            String serverName = stringOrNull(invokeNoArg(pluginObj, "getServerName"));
            if (serverName != null && !serverName.isBlank()) {
                return serverName;
            }
        }
        return null;
    }

    static List<WarpSnapshot> parseHuskHomesWarps(Collection<?> warps, Map<String, WorldRef> worldsByName,
                                                  @Nullable String localServer) {
        Map<String, WarpSnapshot> parsed = new LinkedHashMap<>();
        for (Object warp : warps) {
            if (warp == null) {
                continue;
            }
            if (localServer != null && !localServer.isBlank()) {
                String warpServer = stringOrNull(invokeNoArg(warp, "getServer"));
                if (warpServer != null && !warpServer.isBlank() && !warpServer.equalsIgnoreCase(localServer)) {
                    continue;
                }
            }
            String rawName = stringOrNull(invokeNoArg(warp, "getName"));
            String name = stripColor(rawName);
            if (name.isBlank()) {
                continue;
            }
            Object worldObj = invokeNoArg(warp, "getWorld");
            String worldName = worldObj != null ? stringOrNull(invokeNoArg(worldObj, "getName")) : null;
            WorldRef worldRef = worldName != null ? worldsByName.get(worldName.toLowerCase(Locale.ROOT)) : null;
            if (worldRef == null) {
                continue;
            }
            double x = numberOrZero(invokeNoArg(warp, "getX"));
            double y = numberOrZero(invokeNoArg(warp, "getY"));
            double z = numberOrZero(invokeNoArg(warp, "getZ"));
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
                continue;
            }
            Object meta = invokeNoArg(warp, "getMeta");
            String rawDesc = meta != null ? stringOrNull(invokeNoArg(meta, "getDescription")) : null;
            String desc = rawDesc == null ? null : stripColor(rawDesc);
            parsed.putIfAbsent(name.toLowerCase(Locale.ROOT),
                    new WarpSnapshot(name, "HuskHomes", worldRef, x, y, z, desc));
        }
        return List.copyOf(parsed.values());
    }

    private void collectRawCmiWarps(List<Object> out, Logger logger) {
        Plugin cmi = Bukkit.getPluginManager().getPlugin("CMI");
        if (cmi == null || !cmi.isEnabled()) {
            return;
        }
        try {
            Object warpManager = cmi.getClass().getMethod("getWarpManager").invoke(cmi);
            if (warpManager == null) {
                return;
            }
            Object warpsObj = warpManager.getClass().getMethod("getWarps").invoke(warpManager);
            if (warpsObj instanceof Map<?, ?> warps) {
                for (var entry : warps.entrySet()) {
                    if (entry.getValue() != null) {
                        String key = entry.getKey() instanceof String s ? s : null;
                        out.add(new CmiWarpTask(key, entry.getValue()));
                    }
                }
            }
        } catch (Throwable failure) {
            logger.log(Level.FINE, "Could not read CMI warps", failure);
        }
    }

    static @Nullable WarpSnapshot mapCmiWarp(@Nullable String fallbackKey, Object cmiWarp) {
        if (Boolean.TRUE.equals(invokeNoArg(cmiWarp, "isHidden"))) {
            return null;
        }
        String rawName = stringOrNull(invokeNoArg(cmiWarp, "getName"));
        if (rawName == null || rawName.isBlank()) {
            rawName = fallbackKey;
        }
        String name = stripColor(rawName);
        if (name.isBlank()) {
            return null;
        }
        Object locObj = invokeNoArg(cmiWarp, "getLoc");
        Location loc = locObj instanceof Location direct ? direct
                : (locObj != null && invokeNoArg(locObj, "getBukkitLoc") instanceof Location b ? b : null);
        if (loc == null || loc.getWorld() == null
                || !Double.isFinite(loc.getX()) || !Double.isFinite(loc.getY()) || !Double.isFinite(loc.getZ())) {
            return null;
        }
        World world = loc.getWorld();
        return new WarpSnapshot(
                name, "CMI", new WorldRef(world.getUID(), world.getName()),
                loc.getX(), loc.getY(), loc.getZ(), null);
    }

    private static String stripColor(@Nullable String text) {
        if (text == null) {
            return "";
        }
        return text.replaceAll("§[0-9a-fk-orxA-FK-ORX]", "").strip();
    }
}
