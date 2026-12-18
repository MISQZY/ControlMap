package org.misqzy.controlmap.source.skyblock;

import static org.misqzy.controlmap.core.util.ReflectiveAccess.invokeNoArg;
import static org.misqzy.controlmap.core.util.ReflectiveAccess.invokeWithArg;
import static org.misqzy.controlmap.core.util.ReflectiveAccess.stringOrFallback;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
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
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.server.ServerCommandEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.BoundingBox;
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
import org.misqzy.controlmap.core.util.PlayerNameCache;

/**
 * Reflectively reads SkyBlock islands from SuperiorSkyblock2 and BentoBox (time-sliced on main thread,
 * with all OfflinePlayer UUID resolution deferred to the async processing thread).
 */
final class SkyBlockSourceBackend implements Listener {
    private static final long COMMAND_DEBOUNCE_NANOS = 500_000_000L;
    private static final Pattern COLOR_CODES = Pattern.compile("§[0-9a-fk-orxA-FK-ORX]");

    private final AtomicBoolean dirty = new AtomicBoolean(true);
    private final AtomicLong lastCommandTriggerNanos = new AtomicLong();
    private final PlayerNameCache playerNameCache = new PlayerNameCache();
    private volatile @Nullable SourceContext context;
    private volatile @Nullable SkyBlockSettings settings;
    private volatile @Nullable SkyBlockFrameRenderer renderer;
    private volatile List<SkyBlockIslandSnapshot> lastCaptured = List.of();
    private volatile boolean active;

    void enable(SourceContext context) throws Exception {
        this.context = context;
        SkyBlockSettings loaded = SkyBlockSettings.load(
                context.moduleDirectory(),
                context.localization(),
                context.ignoredWorlds(),
                context.environment().backupManager(),
                context.environment().logger());
        this.settings = loaded;
        this.renderer = new SkyBlockFrameRenderer(loaded);
        if (context.environment().pluginHandle() instanceof Plugin plugin) {
            for (Player online : Bukkit.getOnlinePlayers()) {
                playerNameCache.put(online.getUniqueId(), online.getName());
            }
            Bukkit.getPluginManager().registerEvents(this, plugin);
            registerOptionalSkyBlockEvents(plugin, context.environment().logger());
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

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerJoin(PlayerJoinEvent event) {
        playerNameCache.put(event.getPlayer().getUniqueId(), event.getPlayer().getName());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerCommand(PlayerCommandPreprocessEvent event) {
        if (isIslandMutationCommand(event.getMessage())) {
            long now = System.nanoTime();
            long prev = lastCommandTriggerNanos.get();
            if (now - prev >= COMMAND_DEBOUNCE_NANOS && lastCommandTriggerNanos.compareAndSet(prev, now)) {
                triggerRefresh();
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onServerCommand(ServerCommandEvent event) {
        if (isIslandMutationCommand(event.getCommand())) {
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

    private void registerOptionalSkyBlockEvents(Plugin plugin, Logger logger) {
        if (Bukkit.getPluginManager().isPluginEnabled("SuperiorSkyblock2")) {
            for (String eventClassName : List.of(
                    "com.bgsoftware.superiorskyblock.api.events.IslandCreateEvent",
                    "com.bgsoftware.superiorskyblock.api.events.IslandDisbandEvent",
                    "com.bgsoftware.superiorskyblock.api.events.IslandRenameEvent",
                    "com.bgsoftware.superiorskyblock.api.events.IslandJoinEvent",
                    "com.bgsoftware.superiorskyblock.api.events.IslandKickEvent",
                    "com.bgsoftware.superiorskyblock.api.events.IslandQuitEvent",
                    "com.bgsoftware.superiorskyblock.api.events.IslandTransferEvent",
                    "com.bgsoftware.superiorskyblock.api.events.IslandWorthUpdateEvent",
                    "com.bgsoftware.superiorskyblock.api.events.IslandChangeBorderSizeEvent",
                    "com.bgsoftware.superiorskyblock.api.events.IslandUpgradeEvent"
            )) {
                registerDynamicEvent(plugin, eventClassName, event -> triggerRefresh(), logger);
            }
        }
        if (Bukkit.getPluginManager().isPluginEnabled("BentoBox")) {
            for (String eventClassName : List.of(
                    "world.bentobox.bentobox.api.events.island.IslandCreatedEvent",
                    "world.bentobox.bentobox.api.events.island.IslandDeletedEvent",
                    "world.bentobox.bentobox.api.events.island.IslandResettedEvent",
                    "world.bentobox.bentobox.api.events.island.IslandNameEvent",
                    "world.bentobox.bentobox.api.events.island.IslandProtectedRangeChangeEvent",
                    "world.bentobox.bentobox.api.events.team.TeamJoinedEvent",
                    "world.bentobox.bentobox.api.events.team.TeamLeaveEvent",
                    "world.bentobox.bentobox.api.events.team.TeamKickEvent",
                    "world.bentobox.bentobox.api.events.team.TeamSetownerEvent"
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

    static boolean isIslandMutationCommand(String rawCommand) {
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
        if (!root.equals("is") && !root.equals("island") && !root.equals("ob") && !root.equals("bsb") && !root.equals("ai")) {
            return false;
        }
        String sub = parts[1];
        if (sub.equals("team") && parts.length >= 3) {
            sub = parts[2];
        }
        return switch (sub) {
            case "create", "delete", "disband", "reset", "name", "rename", "setname",
                 "invite", "accept", "kick", "leave", "expel", "transfer", "setowner", "sethome" -> true;
            default -> false;
        };
    }

    private record RawIsland(String provider, Object handle) {}

    record RawIslandData(
            @Nullable SkyBlockIslandSnapshot ready,
            @Nullable String id,
            @Nullable String provider,
            @Nullable WorldRef world,
            @Nullable String rawName,
            @Nullable UUID ownerUuid,
            List<UUID> memberUuids,
            double minX,
            double minZ,
            double maxX,
            double maxZ,
            double centerX,
            double centerY,
            double centerZ
    ) {}

    @Nullable CaptureSession beginCapture(boolean includeMapData, boolean fullDue) {
        if (!includeMapData || renderer == null) {
            return null;
        }
        if (!dirty.getAndSet(false) && !fullDue) {
            return null;
        }
        Logger logger = context != null ? context.environment().logger() : Logger.getLogger("ControlMap-SkyBlock");
        List<RawIsland> raw = new ArrayList<>();
        collectRawSuperiorSkyblock(raw, logger);
        collectRawBentoBox(raw, logger);
        return new SlicedCaptureSession<>(raw, item -> item.provider().equals("SuperiorSkyblock2")
                ? captureSuperiorIsland(item.handle())
                : captureBentoBoxIsland(item.handle()), fullDue);
    }

    @SuppressWarnings("unchecked")
    SourceRenderResult processCapture(CapturedData captured) {
        if (renderer == null) {
            return new SourceRenderResult(Map.of(), 0, 0);
        }
        var data = (SlicedCaptureSession.ListCapturedData<RawIslandData>) captured;
        List<SkyBlockIslandSnapshot> snapshots = new ArrayList<>(data.items().size());
        for (RawIslandData raw : data.items()) {
            if (raw.ready() != null) {
                snapshots.add(raw.ready());
            } else if (raw.id() != null && raw.provider() != null && raw.world() != null) {
                String owner = raw.ownerUuid() != null ? resolvePlayerNameAsync(raw.ownerUuid()) : "Unowned";
                String name = raw.rawName() != null && !raw.rawName().isBlank() ? raw.rawName() : owner;
                List<String> members = new ArrayList<>(raw.memberUuids().size());
                for (UUID memberUuid : raw.memberUuids()) {
                    members.add(resolvePlayerNameAsync(memberUuid));
                }
                snapshots.add(new SkyBlockIslandSnapshot(
                        raw.id(), raw.provider(), raw.world(),
                        name, owner, List.copyOf(members),
                        raw.minX(), raw.minZ(), raw.maxX(), raw.maxZ(),
                        raw.centerX(), raw.centerY(), raw.centerZ(),
                        null, null
                ));
            }
        }
        List<SkyBlockIslandSnapshot> immutable = List.copyOf(snapshots);
        lastCaptured = immutable;
        var worlds = renderer.render(immutable);
        return new SourceRenderResult(worlds, immutable.size(), immutable.size());
    }

    List<String> debugCompletions() {
        return lastCaptured.stream().map(SkyBlockIslandSnapshot::name).sorted().toList();
    }

    Optional<DebugInfo> inspectDebug(String query) {
        for (SkyBlockIslandSnapshot island : lastCaptured) {
            if (island.id().equalsIgnoreCase(query) || island.name().equalsIgnoreCase(query)
                    || island.owner().equalsIgnoreCase(query)) {
                var details = new LinkedHashMap<String, String>();
                details.put("provider", island.provider());
                details.put("name", island.name());
                details.put("owner", island.owner());
                details.put("world", island.world().name());
                details.put("bounds", Math.round(island.minX()) + "," + Math.round(island.minZ())
                        + " .. " + Math.round(island.maxX()) + "," + Math.round(island.maxZ()));
                if (island.level() != null) {
                    details.put("level", island.level());
                }
                if (island.worth() != null) {
                    details.put("worth", island.worth());
                }
                return Optional.of(new DebugInfo(island.name(), SkyBlockSourceModule.ID, details));
            }
        }
        return Optional.empty();
    }

    private void collectRawSuperiorSkyblock(List<RawIsland> out, Logger logger) {
        Plugin plugin = Bukkit.getPluginManager().getPlugin("SuperiorSkyblock2");
        if (plugin == null || !plugin.isEnabled()) {
            return;
        }
        try {
            Class<?> apiClass = Class.forName("com.bgsoftware.superiorskyblock.api.SuperiorSkyblockAPI");
            Object grid = apiClass.getMethod("getGrid").invoke(null);
            Object islandsObj = grid.getClass().getMethod("getIslands").invoke(grid);
            if (islandsObj instanceof Collection<?> islands) {
                for (Object island : islands) {
                    if (island != null) {
                        out.add(new RawIsland("SuperiorSkyblock2", island));
                    }
                }
            }
        } catch (Throwable failure) {
            logger.log(Level.FINE, "Could not read SuperiorSkyblock2 islands", failure);
        }
    }

    private void collectRawBentoBox(List<RawIsland> out, Logger logger) {
        Plugin plugin = Bukkit.getPluginManager().getPlugin("BentoBox");
        if (plugin == null || !plugin.isEnabled()) {
            return;
        }
        try {
            Class<?> apiClass = Class.forName("world.bentobox.bentobox.BentoBox");
            Object instance = apiClass.getMethod("getInstance").invoke(null);
            Object manager = instance.getClass().getMethod("getIslands").invoke(instance);
            Object islandsObj = manager.getClass().getMethod("getIslands").invoke(manager);
            if (islandsObj instanceof Collection<?> islands) {
                for (Object island : islands) {
                    if (island != null) {
                        out.add(new RawIsland("BentoBox", island));
                    }
                }
            }
        } catch (Throwable failure) {
            logger.log(Level.FINE, "Could not read BentoBox islands", failure);
        }
    }

    private @Nullable RawIslandData captureSuperiorIsland(Object island) {
        try {
            if (Boolean.TRUE.equals(invokeNoArg(island, "isDisbanded"))
                    || Boolean.TRUE.equals(invokeNoArg(island, "isDeleted"))) {
                return null;
            }
            Object minObj = invokeNoArg(island, "getMinimumProtected");
            Object maxObj = invokeNoArg(island, "getMaximumProtected");
            if (!(minObj instanceof Location min) || !(maxObj instanceof Location max) || min.getWorld() == null) {
                return null;
            }
            double minX = min.getX();
            double minZ = min.getZ();
            double maxX = max.getX() + 1.0;
            double maxZ = max.getZ() + 1.0;
            if (!Double.isFinite(minX) || !Double.isFinite(minZ) || !Double.isFinite(maxX) || !Double.isFinite(maxZ)
                    || maxX <= minX || maxZ <= minZ) {
                return null;
            }
            World world = min.getWorld();
            Location center = resolveSuperiorCenter(island, world, minX, minZ, maxX, maxZ);
            Object uuidObj = invokeNoArg(island, "getUniqueId");
            String id = "ssb-" + (uuidObj != null ? uuidObj : min.getBlockX() + "_" + min.getBlockZ());
            Object ownerObj = invokeNoArg(island, "getOwner");
            String rawOwner = ownerObj != null ? stripColor(stringOrFallback(invokeNoArg(ownerObj, "getName"), "")) : "";
            String owner = rawOwner.isBlank() ? "Unknown" : rawOwner;
            String rawName = stripColor(stringOrFallback(invokeNoArg(island, "getName"), ""));
            String name = rawName.isBlank() ? owner : rawName;
            List<String> members = extractSuperiorMembers(island, owner);
            String level = formatNumericStat(invokeNoArg(island, "getIslandLevel"));
            String worth = formatNumericStat(invokeNoArg(island, "getWorth"));
            var snapshot = new SkyBlockIslandSnapshot(
                    id, "SuperiorSkyblock2", new WorldRef(world.getUID(), world.getName()),
                    name, owner, members,
                    minX, minZ, maxX, maxZ,
                    center.getX(), center.getY(), center.getZ(),
                    level, worth
            );
            return new RawIslandData(snapshot, null, null, null, null, null, List.of(), 0, 0, 0, 0, 0, 0, 0);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static Location resolveSuperiorCenter(Object island, World world,
                                                  double minX, double minZ, double maxX, double maxZ) {
        Object centerObj = invokeWithArg(island, "getCenter", World.Environment.class, world.getEnvironment());
        if (centerObj instanceof Location loc && Double.isFinite(loc.getX())
                && Double.isFinite(loc.getY()) && Double.isFinite(loc.getZ())) {
            return loc;
        }
        try {
            Class<?> dimClass = Class.forName("com.bgsoftware.superiorskyblock.api.world.Dimension");
            Method getByName = dimClass.getMethod("getByName", String.class);
            Object dim = getByName.invoke(null, world.getEnvironment().name());
            if (dim != null) {
                Object dimCenter = invokeWithArg(island, "getCenter", dimClass, dim);
                if (dimCenter instanceof Location loc && Double.isFinite(loc.getX())
                        && Double.isFinite(loc.getY()) && Double.isFinite(loc.getZ())) {
                    return loc;
                }
            }
        } catch (Throwable ignored) {
        }
        return new Location(world, (minX + maxX) / 2.0, 100.0, (minZ + maxZ) / 2.0);
    }

    /**
     * Minimal main-thread capture of a BentoBox island: defers all OfflinePlayer UUID resolution to async.
     */
    static @Nullable RawIslandData captureBentoBoxIsland(Object island) {
        try {
            if (Boolean.TRUE.equals(invokeNoArg(island, "isDeleted"))
                    || Boolean.TRUE.equals(invokeNoArg(island, "isPurged"))
                    || Boolean.TRUE.equals(invokeNoArg(island, "isSpawn"))
                    || Boolean.TRUE.equals(invokeNoArg(island, "isUnowned"))) {
                return null;
            }
            Object worldObj = invokeNoArg(island, "getWorld");
            if (!(worldObj instanceof World world)) {
                return null;
            }
            double minX;
            double minZ;
            double maxX;
            double maxZ;
            Object bboxObj = invokeNoArg(island, "getProtectionBoundingBox");
            if (bboxObj instanceof BoundingBox bbox) {
                minX = bbox.getMinX();
                minZ = bbox.getMinZ();
                maxX = bbox.getMaxX();
                maxZ = bbox.getMaxZ();
            } else {
                Object minXObj = invokeNoArg(island, "getMinProtectedX");
                Object minZObj = invokeNoArg(island, "getMinProtectedZ");
                Object maxXObj = invokeNoArg(island, "getMaxProtectedX");
                Object maxZObj = invokeNoArg(island, "getMaxProtectedZ");
                if (!(minXObj instanceof Number minXN) || !(minZObj instanceof Number minZN)
                        || !(maxXObj instanceof Number maxXN) || !(maxZObj instanceof Number maxZN)) {
                    return null;
                }
                minX = minXN.doubleValue();
                minZ = minZN.doubleValue();
                maxX = maxXN.doubleValue() + 1.0;
                maxZ = maxZN.doubleValue() + 1.0;
            }
            if (!Double.isFinite(minX) || !Double.isFinite(minZ) || !Double.isFinite(maxX) || !Double.isFinite(maxZ)
                    || maxX <= minX || maxZ <= minZ) {
                return null;
            }
            Object centerObj = invokeNoArg(island, "getCenter");
            double cx = centerObj instanceof Location c && Double.isFinite(c.getX()) ? c.getX() : (minX + maxX) / 2.0;
            double cy = centerObj instanceof Location c && Double.isFinite(c.getY()) ? c.getY() : 100.0;
            double cz = centerObj instanceof Location c && Double.isFinite(c.getZ()) ? c.getZ() : (minZ + maxZ) / 2.0;
            String id = "bb-" + stringOrFallback(invokeNoArg(island, "getUniqueId"),
                    Math.round(minX) + "_" + Math.round(minZ));
            UUID ownerUuid = invokeNoArg(island, "getOwner") instanceof UUID uuid ? uuid : null;
            String rawName = stripColor(stringOrFallback(invokeNoArg(island, "getName"), ""));
            List<UUID> memberUuids = extractBentoMemberUuids(island, ownerUuid);
            return new RawIslandData(
                    null, id, "BentoBox", new WorldRef(world.getUID(), world.getName()),
                    rawName, ownerUuid, memberUuids,
                    minX, minZ, maxX, maxZ,
                    cx, cy, cz
            );
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    static List<String> extractSuperiorMembers(Object island, String ownerName) {
        Object membersObj = invokeWithArg(island, "getIslandMembers", boolean.class, false);
        if (!(membersObj instanceof Collection<?> members)) {
            return List.of();
        }
        List<String> names = new ArrayList<>();
        for (Object member : members) {
            String name = stripColor(stringOrFallback(invokeNoArg(member, "getName"), ""));
            if (!name.isBlank() && !name.equalsIgnoreCase(ownerName)) {
                names.add(name);
            }
        }
        return names;
    }

    static List<UUID> extractBentoMemberUuids(Object island, @Nullable UUID ownerUuid) {
        Object membersObj = invokeNoArg(island, "getMemberSet");
        if (!(membersObj instanceof Collection<?> uuids)) {
            return List.of();
        }
        List<UUID> result = new ArrayList<>(uuids.size());
        for (Object item : uuids) {
            if (item instanceof UUID uuid && !uuid.equals(ownerUuid)) {
                result.add(uuid);
            }
        }
        return result;
    }

    static @Nullable String formatNumericStat(@Nullable Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof BigDecimal bd) {
            return bd.stripTrailingZeros().toPlainString();
        }
        String text = value.toString().strip();
        return text.isBlank() ? null : text;
    }

    private static String stripColor(@Nullable String text) {
        if (text == null) {
            return "";
        }
        return COLOR_CODES.matcher(text).replaceAll("").strip();
    }

    private String resolvePlayerNameAsync(UUID uuid) {
        return playerNameCache.resolve(uuid, id -> {
            OfflinePlayer offline = Bukkit.getOfflinePlayer(id);
            return offline.getName();
        });
    }
}
