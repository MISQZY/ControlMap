package org.misqzy.controlmap.source.lands;

import static org.misqzy.controlmap.core.util.ReflectiveAccess.invokeNoArg;
import static org.misqzy.controlmap.core.util.ReflectiveAccess.numberOrZero;
import static org.misqzy.controlmap.core.util.ReflectiveAccess.stringOrFallback;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Pattern;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.Plugin;
import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.geometry.Cell;
import org.misqzy.controlmap.core.model.IconSpec;
import org.misqzy.controlmap.core.model.LayerDescriptor;
import org.misqzy.controlmap.core.model.ReferencePoint;
import org.misqzy.controlmap.core.model.WorldRef;
import org.misqzy.controlmap.core.module.CaptureSession;
import org.misqzy.controlmap.core.module.CapturedData;
import org.misqzy.controlmap.core.module.DebugInfo;
import org.misqzy.controlmap.core.module.SlicedCaptureSession;
import org.misqzy.controlmap.core.module.SourceContext;
import org.misqzy.controlmap.core.module.SourceRenderResult;
import org.misqzy.controlmap.core.util.PlayerNameCache;

/**
 * Reflectively reads Lands territories via LandsIntegration (time-sliced on main thread,
 * deferring OfflinePlayer lookups to the async processing thread).
 */
final class LandsSourceBackend implements Listener {
    private static final Pattern COLOR_CODES = Pattern.compile("§[0-9a-fk-orxA-FK-ORX]");

    private final AtomicBoolean dirty = new AtomicBoolean(true);
    private final PlayerNameCache ownerNameCache = new PlayerNameCache();
    private volatile @Nullable SourceContext context;
    private volatile @Nullable LandsSettings settings;
    private volatile @Nullable LandsFrameRenderer renderer;
    private volatile @Nullable Object landsIntegration;
    private volatile List<LandSnapshot> lastCaptured = List.of();
    private volatile boolean active;

    void enable(SourceContext context) throws Exception {
        this.context = context;
        LandsSettings loaded = LandsSettings.load(
                context.moduleDirectory(),
                context.localization(),
                context.ignoredWorlds(),
                context.environment().backupManager(),
                context.environment().logger());
        this.settings = loaded;
        this.renderer = new LandsFrameRenderer(loaded);
        if (context.environment().pluginHandle() instanceof Plugin plugin) {
            for (Player online : Bukkit.getOnlinePlayers()) {
                ownerNameCache.put(online.getUniqueId(), online.getName());
            }
            Bukkit.getPluginManager().registerEvents(this, plugin);
            this.landsIntegration = initLandsIntegration(plugin, context.environment().logger());
            registerOptionalLandsEvents(plugin, context.environment().logger());
        }
        this.dirty.set(true);
        this.active = true;
    }

    void disable() {
        active = false;
        HandlerList.unregisterAll(this);
        ownerNameCache.clear();
        landsIntegration = null;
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
        ownerNameCache.put(event.getPlayer().getUniqueId(), event.getPlayer().getName());
    }

    private void triggerRefresh() {
        dirty.set(true);
        var ctx = context;
        if (ctx != null) {
            ctx.requestRefresh().run();
        }
    }

    private static @Nullable Object initLandsIntegration(Plugin plugin, Logger logger) {
        if (!Bukkit.getPluginManager().isPluginEnabled("Lands")) {
            return null;
        }
        try {
            Class<?> integrationClass = Class.forName("me.angeschossen.lands.api.LandsIntegration");
            Method ofMethod = integrationClass.getMethod("of", Plugin.class);
            return ofMethod.invoke(null, plugin);
        } catch (Throwable failure) {
            logger.log(Level.FINE, "Could not initialize LandsIntegration", failure);
            return null;
        }
    }

    private void registerOptionalLandsEvents(Plugin plugin, Logger logger) {
        if (!Bukkit.getPluginManager().isPluginEnabled("Lands")) {
            return;
        }
        for (String eventClassName : List.of(
                "me.angeschossen.lands.api.events.LandCreateEvent",
                "me.angeschossen.lands.api.events.LandDeleteEvent",
                "me.angeschossen.lands.api.events.LandRenameEvent",
                "me.angeschossen.lands.api.events.ChunkPostClaimEvent",
                "me.angeschossen.lands.api.events.ChunkDeleteEvent",
                "me.angeschossen.lands.api.events.LandTrustPlayerEvent",
                "me.angeschossen.lands.api.events.LandUntrustPlayerEvent",
                "me.angeschossen.lands.api.events.nation.NationCreateEvent",
                "me.angeschossen.lands.api.events.nation.NationDeleteEvent"
        )) {
            registerDynamicEvent(plugin, eventClassName, event -> triggerRefresh(), logger);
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

    record RawLandData(
            String id,
            String name,
            @Nullable UUID ownerUuid,
            @Nullable String cachedOwnerName,
            @Nullable String nation,
            int memberCount,
            int totalChunks,
            double balance,
            Map<WorldRef, Set<Cell>> chunksByWorld,
            Map<WorldRef, ReferencePoint> spawnByWorld
    ) {}

    @Nullable CaptureSession beginCapture(boolean includeMapData, boolean fullDue) {
        if (!includeMapData || renderer == null) {
            return null;
        }
        if (!dirty.getAndSet(false) && !fullDue) {
            return null;
        }
        Object integration = landsIntegration;
        if (integration == null && context != null && context.environment().pluginHandle() instanceof Plugin plugin) {
            integration = initLandsIntegration(plugin, context.environment().logger());
            landsIntegration = integration;
        }
        if (integration == null) {
            return null;
        }
        List<Object> rawLands = new ArrayList<>();
        Object landsObj = invokeNoArg(integration, "getLands");
        if (landsObj instanceof Collection<?> lands) {
            for (Object land : lands) {
                if (land != null) {
                    rawLands.add(land);
                }
            }
        }
        return new SlicedCaptureSession<>(rawLands, land -> captureRawLand(land, ownerNameCache), fullDue);
    }

    static @Nullable RawLandData captureRawLand(Object land, @Nullable PlayerNameCache cache) {
        try {
            String rawName = stripColor(stringOrFallback(invokeNoArg(land, "getName"), ""));
            if (rawName.isBlank()) {
                return null;
            }
            Object idObj = invokeNoArg(land, "getId");
            String id = "land-" + (idObj != null ? idObj.toString() : rawName.toLowerCase(java.util.Locale.ROOT));

            UUID ownerUuid = invokeNoArg(land, "getOwnerUID") instanceof UUID u ? u : null;
            String cachedOwner = ownerUuid != null && cache != null ? cache.getCached(ownerUuid) : null;

            Object nationObj = invokeNoArg(land, "getNation");
            String nation = nationObj != null ? stripColor(stringOrFallback(invokeNoArg(nationObj, "getName"), "")) : null;
            if (nation != null && nation.isBlank()) {
                nation = null;
            }

            Object trustedObj = invokeNoArg(land, "getTrustedPlayers");
            int memberCount = trustedObj instanceof Collection<?> col ? col.size() : 1;
            double balance = numberOrZero(invokeNoArg(land, "getBalance"));

            Map<WorldRef, Set<Cell>> chunksByWorld = new HashMap<>();
            int totalChunks = 0;
            Object containersObj = invokeNoArg(land, "getContainers");
            if (containersObj instanceof Collection<?> containers) {
                for (Object container : containers) {
                    if (container == null) {
                        continue;
                    }
                    Object worldObj = invokeNoArg(container, "getWorld");
                    if (!(worldObj instanceof World world)) {
                        continue;
                    }
                    Object chunksObj = invokeNoArg(container, "getChunks");
                    if (!(chunksObj instanceof Collection<?> chunks) || chunks.isEmpty()) {
                        continue;
                    }
                    WorldRef ref = new WorldRef(world.getUID(), world.getName());
                    Set<Cell> cells = chunksByWorld.computeIfAbsent(ref, ignored -> new HashSet<>());
                    for (Object coord : chunks) {
                        if (coord == null) {
                            continue;
                        }
                        Object cxObj = invokeNoArg(coord, "getX");
                        Object czObj = invokeNoArg(coord, "getZ");
                        if (cxObj instanceof Number cx && czObj instanceof Number cz) {
                            if (cells.add(new Cell(cx.intValue(), cz.intValue()))) {
                                totalChunks++;
                            }
                        }
                    }
                }
            }
            if (totalChunks == 0) {
                return null;
            }

            Map<WorldRef, ReferencePoint> spawnByWorld = new HashMap<>();
            Object spawnObj = invokeNoArg(land, "getSpawn");
            if (spawnObj instanceof Location loc && loc.getWorld() != null
                    && Double.isFinite(loc.getX()) && Double.isFinite(loc.getY()) && Double.isFinite(loc.getZ())) {
                World sw = loc.getWorld();
                spawnByWorld.put(new WorldRef(sw.getUID(), sw.getName()),
                        new ReferencePoint(loc.getX(), loc.getY(), loc.getZ()));
            }

            Map<WorldRef, Set<Cell>> immutableChunks = new HashMap<>();
            chunksByWorld.forEach((w, cells) -> immutableChunks.put(w, Set.copyOf(cells)));

            return new RawLandData(id, rawName, ownerUuid, cachedOwner, nation,
                    memberCount, totalChunks, balance, Map.copyOf(immutableChunks), Map.copyOf(spawnByWorld));
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    SourceRenderResult processCapture(CapturedData captured) {
        if (renderer == null) {
            return new SourceRenderResult(Map.of(), 0, 0);
        }
        var data = (SlicedCaptureSession.ListCapturedData<RawLandData>) captured;
        List<LandSnapshot> snapshots = new ArrayList<>(data.items().size());
        int totalClaims = 0;
        for (RawLandData raw : data.items()) {
            String owner = raw.cachedOwnerName();
            if ((owner == null || owner.isBlank()) && raw.ownerUuid() != null) {
                owner = ownerNameCache.resolve(raw.ownerUuid(), id -> {
                    OfflinePlayer offline = Bukkit.getOfflinePlayer(id);
                    return offline.getName();
                });
            }
            if (owner == null || owner.isBlank()) {
                owner = "Unknown";
            }
            totalClaims += raw.totalChunks();
            snapshots.add(new LandSnapshot(
                    raw.id(), raw.name(), owner, raw.nation(),
                    raw.memberCount(), raw.totalChunks(), raw.balance(),
                    raw.chunksByWorld(), raw.spawnByWorld()
            ));
        }
        List<LandSnapshot> immutable = List.copyOf(snapshots);
        lastCaptured = immutable;
        var worlds = renderer.render(immutable);
        return new SourceRenderResult(worlds, immutable.size(), totalClaims);
    }

    List<String> debugCompletions() {
        return lastCaptured.stream().map(LandSnapshot::name).sorted().toList();
    }

    Optional<DebugInfo> inspectDebug(String query) {
        for (LandSnapshot land : lastCaptured) {
            if (land.id().equalsIgnoreCase(query) || land.name().equalsIgnoreCase(query)) {
                var details = new LinkedHashMap<String, String>();
                details.put("owner", land.owner());
                if (land.nation() != null) {
                    details.put("nation", land.nation());
                }
                details.put("chunks", Integer.toString(land.totalChunks()));
                details.put("members", Integer.toString(land.memberCount()));
                return Optional.of(new DebugInfo(land.name(), LandsSourceModule.ID, details));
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
