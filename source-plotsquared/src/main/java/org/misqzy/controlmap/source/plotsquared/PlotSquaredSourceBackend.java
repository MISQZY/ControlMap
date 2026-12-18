package org.misqzy.controlmap.source.plotsquared;

import static org.misqzy.controlmap.core.util.ReflectiveAccess.invokeNoArg;
import static org.misqzy.controlmap.core.util.ReflectiveAccess.stringOrNull;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Pattern;

import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.server.ServerCommandEvent;
import org.bukkit.plugin.Plugin;
import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.geometry.Footprint;
import org.misqzy.controlmap.core.geometry.Footprint.Point;
import org.misqzy.controlmap.core.model.IconSpec;
import org.misqzy.controlmap.core.model.LayerDescriptor;
import org.misqzy.controlmap.core.model.WorldRef;
import org.misqzy.controlmap.core.module.CaptureSession;
import org.misqzy.controlmap.core.module.CapturedData;
import org.misqzy.controlmap.core.module.DebugInfo;
import org.misqzy.controlmap.core.module.SlicedCaptureSession;
import org.misqzy.controlmap.core.module.SourceContext;
import org.misqzy.controlmap.core.module.SourceRenderResult;
import org.misqzy.controlmap.core.util.PlayerNameCache;

/**
 * Reflectively reads PlotSquared v6/v7 plots (time-sliced on main thread,
 * deferring OfflinePlayer lookups to the async processing thread).
 */
final class PlotSquaredSourceBackend implements Listener {
    private static final long COMMAND_DEBOUNCE_NANOS = 500_000_000L;
    private static final Pattern COLOR_CODES = Pattern.compile("§[0-9a-fk-orxA-FK-ORX]");

    private final AtomicBoolean dirty = new AtomicBoolean(true);
    private final AtomicLong lastCommandTriggerNanos = new AtomicLong();
    private final PlayerNameCache playerNameCache = new PlayerNameCache();
    private volatile @Nullable SourceContext context;
    private volatile @Nullable PlotSquaredSettings settings;
    private volatile @Nullable PlotSquaredFrameRenderer renderer;
    private volatile List<PlotSquaredSnapshot> lastCaptured = List.of();
    private volatile boolean active;

    void enable(SourceContext context) throws Exception {
        this.context = context;
        PlotSquaredSettings loaded = PlotSquaredSettings.load(
                context.moduleDirectory(),
                context.localization(),
                context.ignoredWorlds(),
                context.environment().backupManager(),
                context.environment().logger());
        this.settings = loaded;
        this.renderer = new PlotSquaredFrameRenderer(loaded);
        if (context.environment().pluginHandle() instanceof Plugin plugin) {
            for (Player online : Bukkit.getOnlinePlayers()) {
                playerNameCache.put(online.getUniqueId(), online.getName());
            }
            Bukkit.getPluginManager().registerEvents(this, plugin);
        }
        this.dirty.set(true);
        this.active = true;
    }

    void disable() {
        active = false;
        HandlerList.unregisterAll(this);
        playerNameCache.clear();
        settings = null;
        renderer = null;
        lastCaptured = List.of();
        context = null;
    }

    boolean isActive() { return active; }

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

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerJoin(PlayerJoinEvent event) {
        playerNameCache.put(event.getPlayer().getUniqueId(), event.getPlayer().getName());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerCommand(PlayerCommandPreprocessEvent event) {
        if (isPlotMutationCommand(event.getMessage())) {
            long now = System.nanoTime();
            long prev = lastCommandTriggerNanos.get();
            if (now - prev >= COMMAND_DEBOUNCE_NANOS && lastCommandTriggerNanos.compareAndSet(prev, now)) {
                triggerRefresh();
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onServerCommand(ServerCommandEvent event) {
        if (isPlotMutationCommand(event.getCommand())) {
            triggerRefresh();
        }
    }

    private void triggerRefresh() {
        dirty.set(true);
        var ctx = context;
        if (ctx != null) {
            ctx.requestRefresh().run();
        }
    }

    static boolean isPlotMutationCommand(@Nullable String rawCommand) {
        if (rawCommand == null || rawCommand.isBlank()) {
            return false;
        }
        String trimmed = rawCommand.strip().toLowerCase(Locale.ROOT);
        if (trimmed.startsWith("/")) {
            trimmed = trimmed.substring(1);
        }
        String[] parts = trimmed.split("\\s+");
        if (parts.length < 2) {
            return false;
        }
        String root = parts[0];
        int colon = root.indexOf(':');
        if (colon >= 0) {
            root = root.substring(colon + 1);
        }
        if (!root.equals("p") && !root.equals("plot") && !root.equals("plots") && !root.equals("p2") && !root.equals("plotsquared")) {
            return false;
        }
        return switch (parts[1]) {
            case "claim", "c", "auto", "a", "delete", "del", "dispose", "clear",
                 "merge", "unlink", "unmerge", "setowner", "owner", "alias",
                 "trust", "t", "add", "remove", "untrust" -> true;
            default -> false;
        };
    }

    record RawPlotData(
            String id,
            String plotId,
            WorldRef world,
            @Nullable String alias,
            @Nullable UUID ownerUuid,
            @Nullable String cachedOwner,
            List<UUID> trustedUuids,
            List<Footprint> footprints
    ) {}

    @Nullable CaptureSession beginCapture(boolean includeMapData, boolean fullDue) {
        if (!includeMapData || renderer == null) {
            return null;
        }
        if (!dirty.getAndSet(false) && !fullDue) {
            return null;
        }
        Logger logger = context != null ? context.environment().logger() : Logger.getLogger("ControlMap-PlotSquared");
        Map<String, WorldRef> worldsByName = snapshotWorlds();
        List<Object> rawPlots = collectRawPlots(logger);
        return new SlicedCaptureSession<>(rawPlots, plot -> captureRawPlot(plot, worldsByName, playerNameCache), fullDue);
    }

    private static Map<String, WorldRef> snapshotWorlds() {
        Map<String, WorldRef> map = new LinkedHashMap<>();
        for (World world : Bukkit.getWorlds()) {
            map.put(world.getName().toLowerCase(Locale.ROOT), new WorldRef(world.getUID(), world.getName()));
        }
        return Map.copyOf(map);
    }

    private static List<Object> collectRawPlots(Logger logger) {
        Plugin ps = Bukkit.getPluginManager().getPlugin("PlotSquared");
        if (ps == null || !ps.isEnabled()) {
            return List.of();
        }
        try {
            Class<?> apiClass = Class.forName("com.plotsquared.core.PlotAPI");
            Object api = apiClass.getDeclaredConstructor().newInstance();
            Object plotsObj = invokeNoArg(api, "getAllPlots");
            if (!(plotsObj instanceof Collection<?> plots)) {
                return List.of();
            }
            List<Object> out = new ArrayList<>(plots.size());
            for (Object plot : plots) {
                if (plot != null) {
                    out.add(plot);
                }
            }
            return out;
        } catch (Throwable failure) {
            logger.log(Level.FINE, "Could not read PlotSquared plots", failure);
            return List.of();
        }
    }

    static @Nullable RawPlotData captureRawPlot(Object plot, Map<String, WorldRef> worldsByName,
                                                @Nullable PlayerNameCache cache) {
        try {
            if (Boolean.FALSE.equals(invokeNoArg(plot, "isBasePlot"))) {
                return null;
            }
            Object areaObj = invokeNoArg(plot, "getArea");
            String worldName = areaObj != null ? stringOrNull(invokeNoArg(areaObj, "getWorldName")) : null;
            if (worldName == null || worldName.isBlank()) {
                worldName = stringOrNull(invokeNoArg(plot, "getWorldName"));
            }
            WorldRef world = worldName != null ? worldsByName.get(worldName.toLowerCase(Locale.ROOT)) : null;
            if (world == null) {
                return null;
            }
            List<Footprint> footprints = extractRegions(plot);
            if (footprints.isEmpty()) {
                return null;
            }
            Object plotIdObj = invokeNoArg(plot, "getId");
            String plotId = plotIdObj != null ? plotIdObj.toString() : "0;0";
            String id = "ps-" + world.name().toLowerCase(Locale.ROOT).replace('.', '_') + "-" + plotId.replace(';', '_');
            String alias = stripColor(stringOrNull(invokeNoArg(plot, "getAlias")));
            if (alias.isBlank()) {
                alias = null;
            }
            UUID ownerUuid = invokeNoArg(plot, "getOwnerAbs") instanceof UUID u ? u : null;
            String cachedOwner = ownerUuid != null && cache != null ? cache.getCached(ownerUuid) : null;

            Set<UUID> trustedSet = new LinkedHashSet<>();
            addUuids(invokeNoArg(plot, "getTrusted"), trustedSet, ownerUuid);
            addUuids(invokeNoArg(plot, "getMembers"), trustedSet, ownerUuid);

            return new RawPlotData(id, plotId, world, alias, ownerUuid, cachedOwner,
                    List.copyOf(trustedSet), List.copyOf(footprints));
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static List<Footprint> extractRegions(Object plot) {
        Object regionsObj = invokeNoArg(plot, "getRegions");
        if (!(regionsObj instanceof Collection<?> regions) || regions.isEmpty()) {
            return List.of();
        }
        List<Footprint> result = new ArrayList<>(regions.size());
        for (Object region : regions) {
            if (region == null) {
                continue;
            }
            Object minPt = invokeNoArg(region, "getMinimumPoint");
            Object maxPt = invokeNoArg(region, "getMaximumPoint");
            if (minPt == null || maxPt == null) {
                continue;
            }
            Object minXObj = invokeNoArg(minPt, "getX");
            Object minZObj = invokeNoArg(minPt, "getZ");
            Object maxXObj = invokeNoArg(maxPt, "getX");
            Object maxZObj = invokeNoArg(maxPt, "getZ");
            if (minXObj instanceof Number minXN && minZObj instanceof Number minZN
                    && maxXObj instanceof Number maxXN && maxZObj instanceof Number maxZN) {
                double minX = Math.min(minXN.doubleValue(), maxXN.doubleValue());
                double minZ = Math.min(minZN.doubleValue(), maxZN.doubleValue());
                double maxX = Math.max(minXN.doubleValue(), maxXN.doubleValue()) + 1.0;
                double maxZ = Math.max(minZN.doubleValue(), maxZN.doubleValue()) + 1.0;
                if (Double.isFinite(minX) && Double.isFinite(minZ) && Double.isFinite(maxX) && Double.isFinite(maxZ)
                        && maxX > minX && maxZ > minZ) {
                    result.add(new Footprint(List.of(
                            new Point(minX, minZ),
                            new Point(minX, maxZ),
                            new Point(maxX, maxZ),
                            new Point(maxX, minZ)
                    ), List.of()));
                }
            }
        }
        return result;
    }

    private static void addUuids(@Nullable Object raw, Set<UUID> target, @Nullable UUID exclude) {
        if (raw instanceof Collection<?> col) {
            for (Object item : col) {
                if (item instanceof UUID u && !u.equals(exclude)) {
                    target.add(u);
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    SourceRenderResult processCapture(CapturedData captured) {
        if (renderer == null) {
            return new SourceRenderResult(Map.of(), 0, 0);
        }
        var data = (SlicedCaptureSession.ListCapturedData<RawPlotData>) captured;
        List<PlotSquaredSnapshot> snapshots = new ArrayList<>(data.items().size());
        for (RawPlotData raw : data.items()) {
            String owner = raw.cachedOwner();
            if ((owner == null || owner.isBlank()) && raw.ownerUuid() != null) {
                owner = resolveNameAsync(raw.ownerUuid());
            }
            if (owner == null || owner.isBlank()) {
                owner = "Unowned";
            }
            List<String> trustedNames = new ArrayList<>(raw.trustedUuids().size());
            for (UUID uid : raw.trustedUuids()) {
                trustedNames.add(resolveNameAsync(uid));
            }
            snapshots.add(new PlotSquaredSnapshot(
                    raw.id(), raw.plotId(), raw.world(), raw.alias(), owner,
                    List.copyOf(trustedNames), raw.footprints()
            ));
        }
        List<PlotSquaredSnapshot> immutable = List.copyOf(snapshots);
        lastCaptured = immutable;
        var worlds = renderer.render(immutable);
        return new SourceRenderResult(worlds, immutable.size(), immutable.size());
    }

    private String resolveNameAsync(UUID uuid) {
        return playerNameCache.resolve(uuid, id -> {
            OfflinePlayer offline = Bukkit.getOfflinePlayer(id);
            return offline.getName();
        });
    }

    List<String> debugCompletions() {
        return lastCaptured.stream().map(PlotSquaredSnapshot::plotId).sorted().toList();
    }

    Optional<DebugInfo> inspectDebug(String query) {
        for (PlotSquaredSnapshot plot : lastCaptured) {
            if (plot.id().equalsIgnoreCase(query) || plot.plotId().equalsIgnoreCase(query)
                    || plot.displayName().equalsIgnoreCase(query)) {
                var details = new LinkedHashMap<String, String>();
                details.put("plot", plot.plotId());
                details.put("owner", plot.owner());
                details.put("world", plot.world().name());
                details.put("regions", Integer.toString(plot.footprints().size()));
                return Optional.of(new DebugInfo(plot.displayName(), PlotSquaredSourceModule.ID, details));
            }
        }
        return Optional.empty();
    }

    private static String stripColor(@Nullable String text) {
        if (text == null) {
            return "";
        }
        return COLOR_CODES.matcher(text).replaceAll("").strip();
    }
}
