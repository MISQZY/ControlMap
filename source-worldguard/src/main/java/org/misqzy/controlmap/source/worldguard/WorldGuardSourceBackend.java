package org.misqzy.controlmap.source.worldguard;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldedit.math.BlockVector2;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldguard.WorldGuard;
import com.sk89q.worldguard.domains.DefaultDomain;
import com.sk89q.worldguard.protection.flags.Flag;
import com.sk89q.worldguard.protection.flags.RegionGroupFlag;
import com.sk89q.worldguard.protection.managers.RegionManager;
import com.sk89q.worldguard.protection.regions.ProtectedCuboidRegion;
import com.sk89q.worldguard.protection.regions.ProtectedPolygonalRegion;
import com.sk89q.worldguard.protection.regions.ProtectedRegion;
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
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.event.world.WorldUnloadEvent;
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
import org.misqzy.controlmap.core.module.SourceContext;
import org.misqzy.controlmap.core.module.SourceRenderResult;
import org.misqzy.controlmap.core.util.PlayerNameCache;

final class WorldGuardSourceBackend {
    private static final Set<String> WG_ROOT_COMMANDS = Set.of(
            "rg", "region", "regions", "worldguard:rg", "worldguard:region", "worldguard:regions"
    );
    private static final Set<String> WG_ADMIN_COMMANDS = Set.of(
            "wg", "worldguard", "worldguard:wg", "worldguard:worldguard"
    );
    private static final Set<String> WG_MUTATING_SUBCOMMANDS = Set.of(
            "define", "def", "d", "create",
            "redefine", "update", "move",
            "claim",
            "remove", "rem", "delete", "del",
            "flag", "f",
            "addowner", "addown", "ao", "removeowner", "remowner", "remown", "ro",
            "addmember", "addmem", "am", "removemember", "remmember", "remmem", "rm",
            "setparent", "parent", "par",
            "setpriority", "priority", "pri",
            "load", "reload"
    );

    private final AtomicBoolean forceNext = new AtomicBoolean(true);
    private final PlayerNameCache playerNameCache = new PlayerNameCache();
    private volatile @Nullable WorldGuardSettings settings;
    private volatile @Nullable WorldGuardFrameRenderer renderer;
    private volatile @Nullable Listener worldListener;
    private volatile List<WorldGuardRegionSnapshot> latestRegions = List.of();
    private volatile boolean active;

    void enable(SourceContext context) throws Exception {
        WorldGuardFlags.verifyRegistered(context.environment().logger());
        WorldGuardSettings loaded = WorldGuardSettings.load(
                context.moduleDirectory(),
                context.localization(),
                context.ignoredWorlds(),
                context.environment().backupManager(),
                context.environment().logger());
        this.settings = loaded;
        this.renderer = new WorldGuardFrameRenderer(loaded);
        this.forceNext.set(true);
        this.playerNameCache.clear();
        if (context.environment().pluginHandle() instanceof Plugin plugin && plugin.getServer() != null) {
            for (Player online : plugin.getServer().getOnlinePlayers()) {
                playerNameCache.put(online.getUniqueId(), online.getName());
            }
            Listener listener = new Listener() {
                @EventHandler(priority = EventPriority.MONITOR)
                public void onPlayerJoin(PlayerJoinEvent event) {
                    playerNameCache.put(event.getPlayer().getUniqueId(), event.getPlayer().getName());
                }

                @EventHandler
                public void onWorldLoad(WorldLoadEvent event) {
                    scheduleRefresh(context);
                }

                @EventHandler
                public void onWorldUnload(WorldUnloadEvent event) {
                    scheduleRefresh(context);
                }

                @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
                public void onPlayerCommand(PlayerCommandPreprocessEvent event) {
                    if (isRegionMutationCommand(event.getMessage())) {
                        scheduleRefresh(context);
                    }
                }

                @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
                public void onServerCommand(ServerCommandEvent event) {
                    if (isRegionMutationCommand(event.getCommand())) {
                        scheduleRefresh(context);
                    }
                }
            };
            plugin.getServer().getPluginManager().registerEvents(listener, plugin);
            this.worldListener = listener;
        }
        this.active = true;
    }

    private void scheduleRefresh(SourceContext ctx) {
        Runnable trigger = () -> {
            if (!active) {
                return;
            }
            forceNext.set(true);
            ctx.environment().requestRefresh();
        };
        ctx.environment().runGlobal(trigger);
        // Follow-up refresh picks up async WorldGuard mutations (addowner/addmember/reload) and Folia region timing.
        CompletableFuture.delayedExecutor(1500L, TimeUnit.MILLISECONDS).execute(() -> {
            if (active) {
                ctx.environment().runGlobal(trigger);
            }
        });
    }

    static boolean isRegionMutationCommand(String rawCommand) {
        if (rawCommand.isBlank()) {
            return false;
        }
        String trimmed = rawCommand.strip();
        if (trimmed.startsWith("/")) {
            trimmed = trimmed.substring(1).stripLeading();
        }
        String[] parts = trimmed.split("\\s+");
        if (parts.length < 2) {
            return false;
        }
        String root = parts[0].toLowerCase(Locale.ROOT);
        if (WG_ADMIN_COMMANDS.contains(root)) {
            return parts[1].equalsIgnoreCase("reload");
        }
        if (!WG_ROOT_COMMANDS.contains(root)) {
            return false;
        }
        int idx = 1;
        while (idx < parts.length && parts[idx].startsWith("-")) {
            String flag = parts[idx].toLowerCase(Locale.ROOT);
            idx++;
            if (flag.equals("-w") && idx < parts.length) {
                idx++;
            }
        }
        if (idx >= parts.length) {
            return false;
        }
        return WG_MUTATING_SUBCOMMANDS.contains(parts[idx].toLowerCase(Locale.ROOT));
    }

    void disable() {
        active = false;
        Listener listener = worldListener;
        worldListener = null;
        if (listener != null) {
            HandlerList.unregisterAll(listener);
        }
        settings = null;
        renderer = null;
        latestRegions = List.of();
        playerNameCache.clear();
    }

    boolean isActive() {
        return active;
    }

    boolean hasRenderableLayers() {
        WorldGuardFrameRenderer current = renderer;
        return current != null && !current.declaredLayers().isEmpty();
    }

    List<LayerDescriptor> declaredLayers() {
        WorldGuardFrameRenderer current = renderer;
        return current == null ? List.of() : current.declaredLayers();
    }

    Map<String, IconSpec> declaredIcons() {
        WorldGuardFrameRenderer current = renderer;
        return current == null ? Map.of() : current.declaredIcons();
    }

    boolean toolbarButtonRequested() {
        WorldGuardSettings current = settings;
        return current != null && current.toolbarButton();
    }

    void requestFullRescan() {
        forceNext.set(true);
    }

    @Nullable CaptureSession beginCapture(boolean includeMapData, boolean fullDue) {
        WorldGuardSettings currentSettings = settings;
        WorldGuardFrameRenderer currentRenderer = renderer;
        if (!includeMapData || currentSettings == null || currentRenderer == null) {
            return null;
        }
        boolean run = forceNext.getAndSet(false) || fullDue;
        if (!run) {
            return null;
        }
        List<World> worlds = Bukkit.getWorlds().stream()
                .filter(w -> !currentSettings.ignoredWorlds().contains(w.getName().toLowerCase(Locale.ROOT)))
                .toList();
        return new WgCaptureSession(worlds);
    }

    SourceRenderResult processCapture(CapturedData captured) {
        WorldGuardSettings currentSettings = settings;
        WorldGuardFrameRenderer currentRenderer = renderer;
        if (currentRenderer == null || currentSettings == null) {
            return new SourceRenderResult(Map.of(), 0, 0);
        }
        var data = (WgCapturedData) captured;
        List<WorldGuardRegionSnapshot> snapshots = materializeRegionsAsync(data.rawRegions(), currentSettings, playerNameCache);
        latestRegions = snapshots;
        var worlds = currentRenderer.render(snapshots);
        return new SourceRenderResult(worlds, snapshots.size(), snapshots.size());
    }

    List<String> debugCompletions() {
        return latestRegions.stream()
                .map(r -> r.world().name() + ":" + r.id())
                .distinct()
                .sorted()
                .toList();
    }

    Optional<DebugInfo> inspectDebug(String query) {
        WorldGuardSettings currentSettings = settings;
        String worldFilter = null;
        String regionQuery = query;
        int colon = query.indexOf(':');
        if (colon > 0 && colon < query.length() - 1) {
            worldFilter = query.substring(0, colon);
            regionQuery = query.substring(colon + 1);
        }
        for (WorldGuardRegionSnapshot region : latestRegions) {
            if (region.id().equalsIgnoreCase(regionQuery)
                    && (worldFilter == null || region.world().name().equalsIgnoreCase(worldFilter))) {
                var details = new LinkedHashMap<String, String>();
                details.put("world", region.world().name());
                details.put("type", region.type());
                details.put("y", region.minY() + ".." + region.maxY());
                details.put("priority", Integer.toString(region.priority()));
                details.put("owners", region.owners().isEmpty() ? "-" : String.join(", ", region.owners()));
                details.put("members", region.members().isEmpty() ? "-" : String.join(", ", region.members()));
                details.put("flags", region.flags().isEmpty() ? "-" : region.flags().toString());
                if (region.isHiddenByFlag()) {
                    details.put("hidden-by-flag", "true");
                }
                if (currentSettings != null) {
                    List<String> matched = currentSettings.layers().values().stream()
                            .filter(layer -> layer.matches(region))
                            .map(WorldGuardSettings.LayerConfig::key)
                            .toList();
                    details.put("layers", matched.isEmpty() ? "none" : String.join(", ", matched));
                }
                return Optional.of(new DebugInfo(region.id(), WorldGuardSourceModule.ID, details));
            }
        }
        if (currentSettings != null && currentSettings.isRegionIgnored(regionQuery)) {
            var details = new LinkedHashMap<String, String>();
            details.put("ignored", "true");
            return Optional.of(new DebugInfo(regionQuery, WorldGuardSourceModule.ID, details));
        }
        return Optional.empty();
    }

    /**
     * Minimal main-thread capture of a ProtectedRegion: copies raw geometry, domains, and flag chains
     * without sorting, wildcard filtering, TreeMap/TreeSet allocation, or blocking OfflinePlayer lookups.
     */
    private static @Nullable RawRegion captureRawRegion(WorldRef worldRef, ProtectedRegion region) {
        String type;
        double minX = 0, minZ = 0, maxX = 0, maxZ = 0;
        List<BlockVector2> polyPoints = List.of();
        if (region instanceof ProtectedCuboidRegion) {
            BlockVector3 min = region.getMinimumPoint();
            BlockVector3 max = region.getMaximumPoint();
            minX = min.x();
            minZ = min.z();
            maxX = max.x() + 1.0;
            maxZ = max.z() + 1.0;
            type = "cuboid";
        } else if (region instanceof ProtectedPolygonalRegion poly) {
            List<BlockVector2> points = poly.getPoints();
            if (points.size() < 3) {
                return null;
            }
            polyPoints = List.copyOf(points);
            type = "polygon";
        } else {
            return null;
        }
        RawDomain owners = captureRawDomain(region.getOwners());
        RawDomain members = captureRawDomain(region.getMembers());
        List<List<RawFlag>> flagChain = captureRawFlagChain(region);
        return new RawRegion(
                worldRef,
                region.getId(),
                type,
                region.getPriority(),
                region.getMinimumPoint().y(),
                region.getMaximumPoint().y(),
                minX, minZ, maxX, maxZ,
                polyPoints,
                owners,
                members,
                flagChain
        );
    }

    private static RawDomain captureRawDomain(DefaultDomain domain) {
        return new RawDomain(
                List.copyOf(domain.getPlayers()),
                List.copyOf(domain.getUniqueIds()),
                List.copyOf(domain.getGroups())
        );
    }

    private static List<List<RawFlag>> captureRawFlagChain(ProtectedRegion region) {
        var chain = new ArrayList<List<RawFlag>>();
        ProtectedRegion cursor = region;
        int guard = 32;
        while (cursor != null && guard-- > 0) {
            Map<Flag<?>, Object> rawFlags = cursor.getFlags();
            if (!rawFlags.isEmpty()) {
                var level = new ArrayList<RawFlag>(rawFlags.size());
                for (Map.Entry<Flag<?>, Object> entry : rawFlags.entrySet()) {
                    Flag<?> flag = entry.getKey();
                    if (flag != null && !(flag instanceof RegionGroupFlag) && entry.getValue() != null) {
                        level.add(new RawFlag(flag.getName(), String.valueOf(entry.getValue())));
                    }
                }
                chain.add(level);
            }
            cursor = cursor.getParent();
        }
        return chain;
    }

    /**
     * Runs on the async processing thread: applies wildcard filtering, sorts regions, constructs footprints,
     * merges inherited flags, and resolves offline player UUIDs off the server main thread.
     */
    static List<WorldGuardRegionSnapshot> materializeRegionsAsync(List<RawRegion> rawRegions,
                                                                  WorldGuardSettings settings,
                                                                  PlayerNameCache nameCache) {
        List<WorldGuardRegionSnapshot> snapshots = new ArrayList<>(rawRegions.size());
        for (RawRegion raw : rawRegions) {
            if (settings.isRegionIgnored(raw.id())) {
                continue;
            }
            Footprint footprint;
            if ("cuboid".equals(raw.type())) {
                footprint = new Footprint(List.of(
                        new Point(raw.minX(), raw.minZ()),
                        new Point(raw.minX(), raw.maxZ()),
                        new Point(raw.maxX(), raw.maxZ()),
                        new Point(raw.maxX(), raw.minZ())
                ), List.of());
            } else {
                List<Point> outline = raw.polyPoints().stream()
                        .map(p -> new Point(p.x() + 0.5, p.z() + 0.5))
                        .toList();
                footprint = new Footprint(outline, List.of());
            }
            List<String> owners = resolveDomainAsync(raw.owners(), nameCache);
            List<String> members = resolveDomainAsync(raw.members(), nameCache);
            Map<String, String> flags = mergeFlagChain(raw.flagChain());
            snapshots.add(new WorldGuardRegionSnapshot(
                    raw.world(),
                    raw.id(),
                    raw.type(),
                    raw.priority(),
                    raw.minY(),
                    raw.maxY(),
                    footprint,
                    owners,
                    members,
                    flags
            ));
        }
        snapshots.sort(Comparator.comparing((WorldGuardRegionSnapshot r) -> r.world().name())
                .thenComparing(WorldGuardRegionSnapshot::id));
        return List.copyOf(snapshots);
    }

    private static Map<String, String> mergeFlagChain(List<List<RawFlag>> childToParentChain) {
        Map<String, String> flags = new TreeMap<>();
        for (int i = childToParentChain.size() - 1; i >= 0; i--) {
            for (RawFlag flag : childToParentChain.get(i)) {
                flags.put(flag.name().toLowerCase(Locale.ROOT), flag.value());
            }
        }
        return flags;
    }

    private static List<String> resolveDomainAsync(RawDomain domain, PlayerNameCache nameCache) {
        var names = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
        names.addAll(domain.players());
        for (UUID uuid : domain.uuids()) {
            names.add(nameCache.resolve(uuid, WorldGuardSourceBackend::resolveProfileNameSafe));
        }
        for (String group : domain.groups()) {
            names.add("g:" + group);
        }
        return List.copyOf(names);
    }

    private static @Nullable String resolveProfileNameSafe(UUID id) {
        try {
            var profile = WorldGuard.getInstance().getProfileCache().getIfPresent(id);
            if (profile != null && profile.getName() != null && !profile.getName().isBlank()) {
                return profile.getName();
            }
        } catch (RuntimeException | LinkageError ignored) {
        }
        if (Bukkit.getServer() != null && Bukkit.isPrimaryThread()) {
            OfflinePlayer player = Bukkit.getOfflinePlayer(id);
            return player.getName();
        }
        return null;
    }

    record RawFlag(String name, String value) {}

    record RawDomain(List<String> players, List<UUID> uuids, List<String> groups) {}

    record RawRegion(WorldRef world, String id, String type, int priority, int minY, int maxY,
                     double minX, double minZ, double maxX, double maxZ,
                     List<BlockVector2> polyPoints, RawDomain owners, RawDomain members,
                     List<List<RawFlag>> flagChain) {}

    private record WgCapturedData(List<RawRegion> rawRegions) implements CapturedData {
        @Override public boolean full() { return true; }
        @Override public int scannedEntities() { return rawRegions.size(); }
    }

    private static final class WgCaptureSession implements CaptureSession {
        private final List<World> worlds;
        private final List<RawRegion> collected = new ArrayList<>();
        private int worldIndex;
        private @Nullable WorldRef currentWorld;
        private List<ProtectedRegion> currentRegions = List.of();
        private int regionIndex;

        private WgCaptureSession(List<World> worlds) {
            this.worlds = worlds;
        }

        @Override
        public boolean advance(int maxEntries, long deadlineNanos) {
            var container = WorldGuard.getInstance().getPlatform().getRegionContainer();
            for (int step = 0; step < maxEntries && (step == 0 || System.nanoTime() - deadlineNanos < 0); step++) {
                if (regionIndex >= currentRegions.size()) {
                    if (worldIndex >= worlds.size()) {
                        return true;
                    }
                    World bukkitWorld = worlds.get(worldIndex++);
                    RegionManager manager = container.get(BukkitAdapter.adapt(bukkitWorld));
                    if (manager == null) {
                        currentRegions = List.of();
                        regionIndex = 0;
                        continue;
                    }
                    currentWorld = new WorldRef(bukkitWorld.getUID(), bukkitWorld.getName());
                    currentRegions = new ArrayList<>(manager.getRegions().values());
                    regionIndex = 0;
                } else if (currentWorld != null) {
                    ProtectedRegion region = currentRegions.get(regionIndex++);
                    RawRegion raw = captureRawRegion(currentWorld, region);
                    if (raw != null) {
                        collected.add(raw);
                    }
                }
            }
            return worldIndex >= worlds.size() && regionIndex >= currentRegions.size();
        }

        @Override
        public CapturedData finish() {
            return new WgCapturedData(List.copyOf(collected));
        }
    }
}
