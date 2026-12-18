package org.misqzy.controlmap.source.factions;

import static org.misqzy.controlmap.core.util.ReflectiveAccess.invokeNoArg;
import static org.misqzy.controlmap.core.util.ReflectiveAccess.numberOrZero;
import static org.misqzy.controlmap.core.util.ReflectiveAccess.stringOrNull;

import java.lang.reflect.Method;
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
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Pattern;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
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
import org.misqzy.controlmap.source.factions.FactionSnapshot.Kind;

/**
 * Reflectively reads FactionsUUID / SaberFactions claims (time-sliced on main thread)
 * and listens to faction claim/lifecycle events.
 */
final class FactionsSourceBackend implements Listener {
    private static final Pattern COLOR_CODES = Pattern.compile("§[0-9a-fk-orxA-FK-ORX]");

    private final AtomicBoolean dirty = new AtomicBoolean(true);
    private volatile @Nullable SourceContext context;
    private volatile @Nullable FactionsSettings settings;
    private volatile @Nullable FactionsFrameRenderer renderer;
    private volatile List<FactionSnapshot> lastCaptured = List.of();
    private volatile boolean active;

    void enable(SourceContext context) throws Exception {
        this.context = context;
        FactionsSettings loaded = FactionsSettings.load(
                context.moduleDirectory(),
                context.localization(),
                context.ignoredWorlds(),
                context.environment().backupManager(),
                context.environment().logger());
        this.settings = loaded;
        this.renderer = new FactionsFrameRenderer(loaded);
        if (context.environment().pluginHandle() instanceof Plugin plugin) {
            registerOptionalFactionEvents(plugin, context.environment().logger());
        }
        this.dirty.set(true);
        this.active = true;
    }

    void disable() {
        active = false;
        HandlerList.unregisterAll(this);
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

    private void triggerRefresh() {
        dirty.set(true);
        var ctx = context;
        if (ctx != null) {
            ctx.requestRefresh().run();
        }
    }

    private void registerOptionalFactionEvents(Plugin plugin, Logger logger) {
        if (!Bukkit.getPluginManager().isPluginEnabled("Factions")) {
            return;
        }
        for (String eventClassName : List.of(
                "com.massivecraft.factions.event.FactionCreateEvent",
                "com.massivecraft.factions.event.FactionDisbandEvent",
                "com.massivecraft.factions.event.FactionRenameEvent",
                "com.massivecraft.factions.event.LandClaimEvent",
                "com.massivecraft.factions.event.LandUnclaimEvent",
                "com.massivecraft.factions.event.LandUnclaimAllEvent",
                "com.massivecraft.factions.event.FPlayerJoinEvent",
                "com.massivecraft.factions.event.FPlayerLeaveEvent"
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

    private record RawFactionTask(Object faction, Object board, Method getAllClaims) {}

    @Nullable CaptureSession beginCapture(boolean includeMapData, boolean fullDue) {
        if (!includeMapData || renderer == null) {
            return null;
        }
        if (!dirty.getAndSet(false) && !fullDue) {
            return null;
        }
        Logger logger = context != null ? context.environment().logger() : Logger.getLogger("ControlMap-Factions");
        Map<String, WorldRef> worldsByName = snapshotWorlds();
        List<RawFactionTask> tasks = collectRawFactions(logger);
        return new SlicedCaptureSession<>(tasks, task -> captureFaction(task.faction(), task.board(), task.getAllClaims(), worldsByName), fullDue);
    }

    private static Map<String, WorldRef> snapshotWorlds() {
        Map<String, WorldRef> map = new LinkedHashMap<>();
        for (World world : Bukkit.getWorlds()) {
            map.put(world.getName().toLowerCase(Locale.ROOT), new WorldRef(world.getUID(), world.getName()));
        }
        return Map.copyOf(map);
    }

    private static List<RawFactionTask> collectRawFactions(Logger logger) {
        Plugin factionsPlugin = Bukkit.getPluginManager().getPlugin("Factions");
        if (factionsPlugin == null || !factionsPlugin.isEnabled()) {
            return List.of();
        }
        try {
            Class<?> factionsClass = Class.forName("com.massivecraft.factions.Factions");
            Class<?> boardClass = Class.forName("com.massivecraft.factions.Board");
            Class<?> factionClass = Class.forName("com.massivecraft.factions.Faction");
            Object factionsInstance = factionsClass.getMethod("getInstance").invoke(null);
            Object boardInstance = boardClass.getMethod("getInstance").invoke(null);
            if (factionsInstance == null || boardInstance == null) {
                return List.of();
            }
            Method getAllClaims = boardClass.getMethod("getAllClaims", factionClass);
            Object allObj = invokeNoArg(factionsInstance, "getAllFactions");
            if (!(allObj instanceof Collection<?> factions)) {
                return List.of();
            }
            List<RawFactionTask> tasks = new ArrayList<>(factions.size());
            for (Object faction : factions) {
                if (faction != null) {
                    tasks.add(new RawFactionTask(faction, boardInstance, getAllClaims));
                }
            }
            return tasks;
        } catch (Throwable failure) {
            logger.log(Level.FINE, "Could not read Factions claims", failure);
            return List.of();
        }
    }

    static @Nullable FactionSnapshot captureFaction(Object faction, Object board, Method getAllClaims,
                                                    Map<String, WorldRef> worldsByName) {
        try {
            if (Boolean.TRUE.equals(invokeNoArg(faction, "isWilderness"))) {
                return null;
            }
            Object claimsObj = getAllClaims.invoke(board, faction);
            if (!(claimsObj instanceof Collection<?> claims) || claims.isEmpty()) {
                return null;
            }
            Map<WorldRef, Set<Cell>> chunksByWorld = new HashMap<>();
            int totalChunks = 0;
            for (Object fLoc : claims) {
                if (fLoc == null) {
                    continue;
                }
                String worldName = stringOrNull(invokeNoArg(fLoc, "getWorldName"));
                WorldRef ref = worldName != null ? worldsByName.get(worldName.toLowerCase(Locale.ROOT)) : null;
                if (ref == null) {
                    continue;
                }
                Object cxObj = invokeNoArg(fLoc, "getX");
                Object czObj = invokeNoArg(fLoc, "getZ");
                if (cxObj instanceof Number cx && czObj instanceof Number cz) {
                    if (chunksByWorld.computeIfAbsent(ref, ignored -> new HashSet<>())
                            .add(new Cell(cx.intValue(), cz.intValue()))) {
                        totalChunks++;
                    }
                }
            }
            if (totalChunks == 0) {
                return null;
            }
            Kind kind;
            if (Boolean.TRUE.equals(invokeNoArg(faction, "isSafeZone"))) {
                kind = Kind.SAFEZONE;
            } else if (Boolean.TRUE.equals(invokeNoArg(faction, "isWarZone"))) {
                kind = Kind.WARZONE;
            } else {
                kind = Kind.NORMAL;
            }
            String tag = stripColor(stringOrNull(invokeNoArg(faction, "getTag")));
            if (tag.isBlank()) {
                tag = kind == Kind.SAFEZONE ? "SafeZone" : (kind == Kind.WARZONE ? "WarZone" : "Faction");
            }
            String rawId = stringOrNull(invokeNoArg(faction, "getId"));
            String id = "fac-" + (rawId != null && !rawId.isBlank() ? rawId : tag.toLowerCase(Locale.ROOT));
            String description = stripColor(stringOrNull(invokeNoArg(faction, "getDescription")));
            Object adminObj = invokeNoArg(faction, "getFPlayerAdmin");
            String leader = adminObj != null ? stripColor(stringOrNull(invokeNoArg(adminObj, "getName"))) : null;
            Object playersObj = invokeNoArg(faction, "getFPlayers");
            int members = playersObj instanceof Collection<?> col ? col.size() : 0;
            int power = (int) Math.round(numberOrZero(invokeNoArg(faction, "getPower")));
            int powerMax = (int) Math.round(numberOrZero(invokeNoArg(faction, "getPowerMax")));

            Map<WorldRef, ReferencePoint> homeByWorld = new HashMap<>();
            Object homeObj = invokeNoArg(faction, "getHome");
            if (homeObj instanceof Location loc && loc.getWorld() != null
                    && Double.isFinite(loc.getX()) && Double.isFinite(loc.getY()) && Double.isFinite(loc.getZ())) {
                World hw = loc.getWorld();
                homeByWorld.put(new WorldRef(hw.getUID(), hw.getName()),
                        new ReferencePoint(loc.getX(), loc.getY(), loc.getZ()));
            }

            Map<WorldRef, Set<Cell>> immutableChunks = new HashMap<>();
            chunksByWorld.forEach((w, cells) -> immutableChunks.put(w, Set.copyOf(cells)));

            return new FactionSnapshot(id, tag, description, leader, kind, members, totalChunks,
                    power, powerMax, Map.copyOf(immutableChunks), Map.copyOf(homeByWorld));
        } catch (Throwable ignored) {
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    SourceRenderResult processCapture(CapturedData captured) {
        if (renderer == null) {
            return new SourceRenderResult(Map.of(), 0, 0);
        }
        var data = (SlicedCaptureSession.ListCapturedData<FactionSnapshot>) captured;
        List<FactionSnapshot> factions = List.copyOf(data.items());
        int totalClaims = factions.stream().mapToInt(FactionSnapshot::totalChunks).sum();
        lastCaptured = factions;
        var worlds = renderer.render(factions);
        return new SourceRenderResult(worlds, factions.size(), totalClaims);
    }

    List<String> debugCompletions() {
        return lastCaptured.stream().map(FactionSnapshot::tag).sorted().toList();
    }

    Optional<DebugInfo> inspectDebug(String query) {
        for (FactionSnapshot faction : lastCaptured) {
            if (faction.id().equalsIgnoreCase(query) || faction.tag().equalsIgnoreCase(query)) {
                var details = new LinkedHashMap<String, String>();
                details.put("kind", faction.kind().name());
                if (faction.leader() != null) {
                    details.put("leader", faction.leader());
                }
                details.put("chunks", Integer.toString(faction.totalChunks()));
                details.put("power", faction.power() + "/" + faction.powerMax());
                return Optional.of(new DebugInfo(faction.tag(), FactionsSourceModule.ID, details));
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
