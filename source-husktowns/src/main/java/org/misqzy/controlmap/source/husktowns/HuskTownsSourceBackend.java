package org.misqzy.controlmap.source.husktowns;

import static org.misqzy.controlmap.core.util.ReflectiveAccess.invokeNoArg;
import static org.misqzy.controlmap.core.util.ReflectiveAccess.numberOrZero;
import static org.misqzy.controlmap.core.util.ReflectiveAccess.stringOrNull;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Pattern;

import org.bukkit.Bukkit;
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
import org.misqzy.controlmap.core.util.ColorUtil;
import org.misqzy.controlmap.core.util.PlayerNameCache;

/**
 * Reflectively reads HuskTowns claims and towns (time-sliced on main thread,
 * deferring OfflinePlayer lookups to the async processing thread).
 */
final class HuskTownsSourceBackend implements Listener {
    private static final Pattern COLOR_CODES = Pattern.compile("§[0-9a-fk-orxA-FK-ORX]");

    private final AtomicBoolean dirty = new AtomicBoolean(true);
    private final PlayerNameCache mayorNameCache = new PlayerNameCache();
    private volatile @Nullable SourceContext context;
    private volatile @Nullable HuskTownsSettings settings;
    private volatile @Nullable HuskTownsFrameRenderer renderer;
    private volatile List<HuskTownSnapshot> lastCaptured = List.of();
    private volatile boolean active;

    void enable(SourceContext context) throws Exception {
        this.context = context;
        HuskTownsSettings loaded = HuskTownsSettings.load(
                context.moduleDirectory(),
                context.localization(),
                context.ignoredWorlds(),
                context.environment().backupManager(),
                context.environment().logger());
        this.settings = loaded;
        this.renderer = new HuskTownsFrameRenderer(loaded);
        if (context.environment().pluginHandle() instanceof Plugin plugin) {
            for (Player online : Bukkit.getOnlinePlayers()) {
                mayorNameCache.put(online.getUniqueId(), online.getName());
            }
            Bukkit.getPluginManager().registerEvents(this, plugin);
            registerOptionalHuskTownsEvents(plugin, context.environment().logger());
        }
        this.dirty.set(true);
        this.active = true;
    }

    void disable() {
        active = false;
        HandlerList.unregisterAll(this);
        mayorNameCache.clear();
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
        mayorNameCache.put(event.getPlayer().getUniqueId(), event.getPlayer().getName());
    }

    private void triggerRefresh() {
        dirty.set(true);
        var ctx = context;
        if (ctx != null) {
            ctx.requestRefresh().run();
        }
    }

    private void registerOptionalHuskTownsEvents(Plugin plugin, Logger logger) {
        if (!Bukkit.getPluginManager().isPluginEnabled("HuskTowns")) {
            return;
        }
        for (String eventClassName : List.of(
                "net.william278.husktowns.events.TownCreateEvent",
                "net.william278.husktowns.events.TownDisbandEvent",
                "net.william278.husktowns.events.TownUpdateEvent",
                "net.william278.husktowns.events.ClaimEvent",
                "net.william278.husktowns.events.UnClaimEvent",
                "net.william278.husktowns.events.UnClaimAllEvent",
                "net.william278.husktowns.events.MemberJoinEvent",
                "net.william278.husktowns.events.MemberLeaveEvent"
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

    record RawTownEntry(
            String id,
            String name,
            @Nullable UUID mayorUuid,
            @Nullable String cachedMayor,
            @Nullable String bio,
            int level,
            int memberCount,
            int totalChunks,
            double money,
            @Nullable Integer customColorRgb,
            Map<WorldRef, Set<Cell>> chunksByWorld,
            Map<WorldRef, ReferencePoint> spawnByWorld
    ) {}

    private record WorldClaimsTask(WorldRef world, Object claimWorld) {}

    @Nullable CaptureSession beginCapture(boolean includeMapData, boolean fullDue) {
        if (!includeMapData || renderer == null) {
            return null;
        }
        if (!dirty.getAndSet(false) && !fullDue) {
            return null;
        }
        Logger logger = context != null ? context.environment().logger() : Logger.getLogger("ControlMap-HuskTowns");
        Map<String, WorldRef> worldsByName = snapshotWorlds();
        List<WorldClaimsTask> tasks = collectClaimWorlds(worldsByName, logger);
        return new SlicedCaptureSession<>(tasks, task -> captureWorldClaims(task.world(), task.claimWorld(), worldsByName, mayorNameCache), fullDue);
    }

    private static Map<String, WorldRef> snapshotWorlds() {
        Map<String, WorldRef> map = new LinkedHashMap<>();
        for (World world : Bukkit.getWorlds()) {
            map.put(world.getName().toLowerCase(Locale.ROOT), new WorldRef(world.getUID(), world.getName()));
        }
        return Map.copyOf(map);
    }

    private static List<WorldClaimsTask> collectClaimWorlds(Map<String, WorldRef> worldsByName, Logger logger) {
        Plugin ht = Bukkit.getPluginManager().getPlugin("HuskTowns");
        if (ht == null || !ht.isEnabled()) {
            return List.of();
        }
        try {
            Class<?> apiClass = Class.forName("net.william278.husktowns.api.HuskTownsAPI");
            Object api = apiClass.getMethod("getInstance").invoke(null);
            Object claimWorldsObj = invokeNoArg(api, "getClaimWorlds");
            if (!(claimWorldsObj instanceof Map<?, ?> claimWorlds)) {
                return List.of();
            }
            List<WorldClaimsTask> tasks = new ArrayList<>();
            for (var entry : claimWorlds.entrySet()) {
                if (entry.getKey() instanceof String worldName && entry.getValue() != null) {
                    WorldRef ref = worldsByName.get(worldName.toLowerCase(Locale.ROOT));
                    if (ref != null) {
                        tasks.add(new WorldClaimsTask(ref, entry.getValue()));
                    }
                }
            }
            return tasks;
        } catch (Throwable failure) {
            logger.log(Level.FINE, "Could not read HuskTowns claim worlds", failure);
            return List.of();
        }
    }

    static List<RawTownEntry> captureWorldClaims(WorldRef world, Object claimWorld,
                                                 Map<String, WorldRef> worldsByName,
                                                 @Nullable PlayerNameCache cache) {
        Object claimsObj = invokeNoArg(claimWorld, "getClaims");
        if (!(claimsObj instanceof Collection<?> claims) || claims.isEmpty()) {
            return List.of();
        }
        Map<String, MutableTown> byId = new LinkedHashMap<>();
        for (Object townClaim : claims) {
            if (townClaim == null) {
                continue;
            }
            Object townObj = firstNonNull(invokeNoArg(townClaim, "town"), invokeNoArg(townClaim, "getTown"));
            Object claimObj = firstNonNull(invokeNoArg(townClaim, "claim"), invokeNoArg(townClaim, "getClaim"));
            if (townObj == null || claimObj == null) {
                continue;
            }
            Object chunkObj = firstNonNull(invokeNoArg(claimObj, "getChunk"), invokeNoArg(claimObj, "chunk"));
            if (chunkObj == null) {
                continue;
            }
            Object cxObj = firstNonNull(invokeNoArg(chunkObj, "getX"), invokeNoArg(chunkObj, "x"));
            Object czObj = firstNonNull(invokeNoArg(chunkObj, "getZ"), invokeNoArg(chunkObj, "z"));
            if (!(cxObj instanceof Number cx) || !(czObj instanceof Number cz)) {
                continue;
            }
            String rawName = stripColor(stringOrNull(invokeNoArg(townObj, "getName")));
            if (rawName.isBlank()) {
                continue;
            }
            Object idObj = invokeNoArg(townObj, "getId");
            String id = "ht-" + (idObj != null ? idObj.toString() : rawName.toLowerCase(Locale.ROOT));
            MutableTown acc = byId.computeIfAbsent(id, ignored -> extractTownMeta(id, rawName, townObj, worldsByName, cache));
            acc.cells.add(new Cell(cx.intValue(), cz.intValue()));
        }
        List<RawTownEntry> out = new ArrayList<>(byId.size());
        for (MutableTown acc : byId.values()) {
            if (acc.cells.isEmpty()) {
                continue;
            }
            out.add(new RawTownEntry(
                    acc.id, acc.name, acc.mayorUuid, acc.cachedMayor, acc.bio,
                    acc.level, acc.memberCount, acc.cells.size(), acc.money, acc.customColorRgb,
                    Map.of(world, Set.copyOf(acc.cells)),
                    acc.spawnByWorld
            ));
        }
        return out;
    }

    private static MutableTown extractTownMeta(String id, String name, Object townObj,
                                               Map<String, WorldRef> worldsByName,
                                               @Nullable PlayerNameCache cache) {
        UUID mayorUuid = invokeNoArg(townObj, "getMayor") instanceof UUID u ? u : null;
        String cachedMayor = mayorUuid != null && cache != null ? cache.getCached(mayorUuid) : null;
        String bio = unwrapOptionalString(invokeNoArg(townObj, "getBio"));
        int level = (int) numberOrZero(invokeNoArg(townObj, "getLevel"));
        double money = numberOrZero(invokeNoArg(townObj, "getMoney"));
        int members = 1;
        Object membersObj = invokeNoArg(townObj, "getMembers");
        if (membersObj instanceof Map<?, ?> map) {
            members = map.size();
        } else if (membersObj instanceof Collection<?> col) {
            members = col.size();
        }
        Integer customRgb = parseTownColor(invokeNoArg(townObj, "getColorRgb"));
        Map<WorldRef, ReferencePoint> spawns = new HashMap<>();
        Object spawnOpt = invokeNoArg(townObj, "getSpawn");
        Object spawn = spawnOpt instanceof Optional<?> opt ? opt.orElse(null) : spawnOpt;
        if (spawn != null) {
            Object pos = invokeNoArg(spawn, "getPosition");
            if (pos != null) {
                Object posWorld = invokeNoArg(pos, "getWorld");
                String posWorldName = posWorld != null ? stringOrNull(invokeNoArg(posWorld, "getName")) : null;
                WorldRef ref = posWorldName != null ? worldsByName.get(posWorldName.toLowerCase(Locale.ROOT)) : null;
                Object xObj = invokeNoArg(pos, "getX");
                Object yObj = invokeNoArg(pos, "getY");
                Object zObj = invokeNoArg(pos, "getZ");
                if (ref != null && xObj instanceof Number x && yObj instanceof Number y && zObj instanceof Number z
                        && Double.isFinite(x.doubleValue()) && Double.isFinite(y.doubleValue()) && Double.isFinite(z.doubleValue())) {
                    spawns.put(ref, new ReferencePoint(x.doubleValue(), y.doubleValue(), z.doubleValue()));
                }
            }
        }
        return new MutableTown(id, name, mayorUuid, cachedMayor, bio, level, members, money, customRgb, Map.copyOf(spawns));
    }

    private static @Nullable Integer parseTownColor(@Nullable Object raw) {
        if (raw instanceof Number num) {
            return num.intValue() & 0xFFFFFF;
        }
        if (raw instanceof String hex && !hex.isBlank()) {
            try {
                int parsed = ColorUtil.parseHexRgb(hex, -1);
                return parsed >= 0 ? parsed : null;
            } catch (RuntimeException ignored) {
            }
        }
        return null;
    }

    private static @Nullable String unwrapOptionalString(@Nullable Object raw) {
        Object unwrapped = raw instanceof Optional<?> opt ? opt.orElse(null) : raw;
        if (unwrapped instanceof String s) {
            String clean = stripColor(s);
            return clean.isBlank() ? null : clean;
        }
        return null;
    }

    private static @Nullable Object firstNonNull(@Nullable Object a, @Nullable Object b) {
        return a != null ? a : b;
    }

    private static final class MutableTown {
        final String id;
        final String name;
        final @Nullable UUID mayorUuid;
        final @Nullable String cachedMayor;
        final @Nullable String bio;
        final int level;
        final int memberCount;
        final double money;
        final @Nullable Integer customColorRgb;
        final Map<WorldRef, ReferencePoint> spawnByWorld;
        final Set<Cell> cells = new HashSet<>();

        MutableTown(String id, String name, @Nullable UUID mayorUuid, @Nullable String cachedMayor,
                    @Nullable String bio, int level, int memberCount, double money,
                    @Nullable Integer customColorRgb, Map<WorldRef, ReferencePoint> spawnByWorld) {
            this.id = id;
            this.name = name;
            this.mayorUuid = mayorUuid;
            this.cachedMayor = cachedMayor;
            this.bio = bio;
            this.level = level;
            this.memberCount = memberCount;
            this.money = money;
            this.customColorRgb = customColorRgb;
            this.spawnByWorld = spawnByWorld;
        }
    }

    @SuppressWarnings("unchecked")
    SourceRenderResult processCapture(CapturedData captured) {
        if (renderer == null) {
            return new SourceRenderResult(Map.of(), 0, 0);
        }
        var data = (SlicedCaptureSession.ListCapturedData<List<RawTownEntry>>) captured;
        Map<String, MergedTown> merged = new LinkedHashMap<>();
        for (List<RawTownEntry> worldEntries : data.items()) {
            for (RawTownEntry entry : worldEntries) {
                MergedTown acc = merged.computeIfAbsent(entry.id(), ignored -> new MergedTown(entry));
                acc.chunksByWorld.putAll(entry.chunksByWorld());
                acc.spawnByWorld.putAll(entry.spawnByWorld());
                acc.totalChunks += entry.totalChunks();
            }
        }
        List<HuskTownSnapshot> snapshots = new ArrayList<>(merged.size());
        int totalClaims = 0;
        for (MergedTown acc : merged.values()) {
            RawTownEntry meta = acc.meta;
            String mayor = meta.cachedMayor();
            if ((mayor == null || mayor.isBlank()) && meta.mayorUuid() != null) {
                mayor = mayorNameCache.resolve(meta.mayorUuid(), id -> {
                    OfflinePlayer offline = Bukkit.getOfflinePlayer(id);
                    return offline.getName();
                });
            }
            if (mayor == null || mayor.isBlank()) {
                mayor = "Unknown";
            }
            totalClaims += acc.totalChunks;
            snapshots.add(new HuskTownSnapshot(
                    meta.id(), meta.name(), mayor, meta.bio(),
                    meta.level(), meta.memberCount(), acc.totalChunks, meta.money(),
                    meta.customColorRgb(), acc.chunksByWorld, acc.spawnByWorld
            ));
        }
        List<HuskTownSnapshot> immutable = List.copyOf(snapshots);
        lastCaptured = immutable;
        var worlds = renderer.render(immutable);
        return new SourceRenderResult(worlds, immutable.size(), totalClaims);
    }

    private static final class MergedTown {
        final RawTownEntry meta;
        final Map<WorldRef, Set<Cell>> chunksByWorld = new HashMap<>();
        final Map<WorldRef, ReferencePoint> spawnByWorld = new HashMap<>();
        int totalChunks;

        MergedTown(RawTownEntry meta) {
            this.meta = meta;
        }
    }

    List<String> debugCompletions() {
        return lastCaptured.stream().map(HuskTownSnapshot::name).sorted().toList();
    }

    Optional<DebugInfo> inspectDebug(String query) {
        for (HuskTownSnapshot town : lastCaptured) {
            if (town.id().equalsIgnoreCase(query) || town.name().equalsIgnoreCase(query)) {
                var details = new LinkedHashMap<String, String>();
                details.put("mayor", town.mayor());
                details.put("level", Integer.toString(town.level()));
                details.put("chunks", Integer.toString(town.totalChunks()));
                details.put("members", Integer.toString(town.memberCount()));
                return Optional.of(new DebugInfo(town.name(), HuskTownsSourceModule.ID, details));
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
