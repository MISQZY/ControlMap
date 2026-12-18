package org.misqzy.controlmap.source.griefprevention;

import static org.misqzy.controlmap.core.util.ReflectiveAccess.invokeNoArg;
import static org.misqzy.controlmap.core.util.ReflectiveAccess.stringOrFallback;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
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
 * Reflectively reads GriefPrevention claims (time-sliced on main thread) and listens to claim lifecycle events.
 */
final class GriefPreventionSourceBackend implements Listener {
    private final AtomicBoolean dirty = new AtomicBoolean(true);
    private volatile @Nullable SourceContext context;
    private volatile @Nullable GriefPreventionSettings settings;
    private volatile @Nullable GriefPreventionFrameRenderer renderer;
    private volatile List<GriefPreventionClaimSnapshot> lastCaptured = List.of();
    private volatile boolean active;

    void enable(SourceContext context) throws Exception {
        this.context = context;
        GriefPreventionSettings loaded = GriefPreventionSettings.load(
                context.moduleDirectory(),
                context.localization(),
                context.ignoredWorlds(),
                context.environment().backupManager(),
                context.environment().logger());
        this.settings = loaded;
        this.renderer = new GriefPreventionFrameRenderer(loaded);
        if (context.environment().pluginHandle() instanceof Plugin plugin) {
            registerOptionalClaimEvents(plugin, context.environment().logger());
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

    private void triggerRefresh() {
        dirty.set(true);
        var ctx = context;
        if (ctx != null) {
            ctx.requestRefresh().run();
        }
    }

    private void registerOptionalClaimEvents(Plugin plugin, Logger logger) {
        if (!Bukkit.getPluginManager().isPluginEnabled("GriefPrevention")) {
            return;
        }
        for (String eventClassName : List.of(
                "me.ryanhamshire.GriefPrevention.events.ClaimCreatedEvent",
                "me.ryanhamshire.GriefPrevention.events.ClaimDeletedEvent",
                "me.ryanhamshire.GriefPrevention.events.ClaimExtendEvent",
                "me.ryanhamshire.GriefPrevention.events.ClaimResizeEvent",
                "me.ryanhamshire.GriefPrevention.events.ClaimModifiedEvent",
                "me.ryanhamshire.GriefPrevention.events.ClaimExpirationEvent"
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

    private record RawClaimItem(Object claim, boolean subclaim) {}

    @Nullable CaptureSession beginCapture(boolean includeMapData, boolean fullDue) {
        if (!includeMapData || renderer == null) {
            return null;
        }
        if (!dirty.getAndSet(false) && !fullDue) {
            return null;
        }
        GriefPreventionSettings cfg = settings;
        boolean includeSubclaims = cfg != null && cfg.showSubclaims();
        Logger logger = context != null ? context.environment().logger() : Logger.getLogger("ControlMap-GriefPrevention");
        List<RawClaimItem> items = new ArrayList<>();
        collectRawClaims(items, includeSubclaims, logger);
        return new SlicedCaptureSession<>(items, item -> captureClaim(item.claim(), item.subclaim()), fullDue);
    }

    @SuppressWarnings("unchecked")
    SourceRenderResult processCapture(CapturedData captured) {
        if (renderer == null) {
            return new SourceRenderResult(Map.of(), 0, 0);
        }
        var data = (SlicedCaptureSession.ListCapturedData<GriefPreventionClaimSnapshot>) captured;
        List<GriefPreventionClaimSnapshot> claims = List.copyOf(data.items());
        lastCaptured = claims;
        var worlds = renderer.render(claims);
        return new SourceRenderResult(worlds, claims.size(), claims.size());
    }

    List<String> debugCompletions() {
        return lastCaptured.stream().map(GriefPreventionClaimSnapshot::id).sorted().toList();
    }

    Optional<DebugInfo> inspectDebug(String query) {
        for (GriefPreventionClaimSnapshot claim : lastCaptured) {
            if (claim.id().equalsIgnoreCase(query) || claim.owner().equalsIgnoreCase(query)) {
                var details = new LinkedHashMap<String, String>();
                details.put("owner", claim.owner());
                details.put("admin", Boolean.toString(claim.adminClaim()));
                details.put("world", claim.world().name());
                details.put("area", Integer.toString(claim.area()));
                details.put("bounds", Math.round(claim.minX()) + "," + Math.round(claim.minZ())
                        + " .. " + Math.round(claim.maxX()) + "," + Math.round(claim.maxZ()));
                return Optional.of(new DebugInfo(claim.id(), GriefPreventionSourceModule.ID, details));
            }
        }
        return Optional.empty();
    }

    private void collectRawClaims(List<RawClaimItem> out, boolean includeSubclaims, Logger logger) {
        Plugin gp = Bukkit.getPluginManager().getPlugin("GriefPrevention");
        if (gp == null || !gp.isEnabled()) {
            return;
        }
        try {
            Class<?> gpClass = Class.forName("me.ryanhamshire.GriefPrevention.GriefPrevention");
            Object instance = gpClass.getField("instance").get(null);
            if (instance == null) {
                return;
            }
            Object dataStore = gpClass.getField("dataStore").get(instance);
            if (dataStore == null) {
                return;
            }
            Object claimsObj = invokeNoArg(dataStore, "getClaims");
            if (claimsObj instanceof Collection<?> claims) {
                for (Object claim : claims) {
                    if (claim == null) {
                        continue;
                    }
                    out.add(new RawClaimItem(claim, false));
                    if (includeSubclaims) {
                        for (Object child : readChildren(claim)) {
                            if (child != null) {
                                out.add(new RawClaimItem(child, true));
                            }
                        }
                    }
                }
            }
        } catch (Throwable failure) {
            logger.log(Level.FINE, "Could not read GriefPrevention claims", failure);
        }
    }

    static @Nullable GriefPreventionClaimSnapshot captureClaim(Object claim, boolean subclaim) {
        try {
            if (Boolean.FALSE.equals(readField(claim, "inDataStore"))) {
                return null;
            }
            Object lesserObj = invokeNoArg(claim, "getLesserBoundaryCorner");
            Object greaterObj = invokeNoArg(claim, "getGreaterBoundaryCorner");
            if (!(lesserObj instanceof Location lesser) || !(greaterObj instanceof Location greater)
                    || lesser.getWorld() == null) {
                return null;
            }
            World world = lesser.getWorld();
            double minX = Math.min(lesser.getBlockX(), greater.getBlockX());
            double minZ = Math.min(lesser.getBlockZ(), greater.getBlockZ());
            double maxX = Math.max(lesser.getBlockX(), greater.getBlockX()) + 1.0;
            double maxZ = Math.max(lesser.getBlockZ(), greater.getBlockZ()) + 1.0;
            if (!Double.isFinite(minX) || !Double.isFinite(minZ) || !Double.isFinite(maxX) || !Double.isFinite(maxZ)
                    || maxX <= minX || maxZ <= minZ) {
                return null;
            }
            double refY = Double.isFinite(lesser.getY()) ? lesser.getY() : 64.0;
            boolean adminClaim = Boolean.TRUE.equals(invokeNoArg(claim, "isAdminClaim"));
            String owner = stringOrFallback(invokeNoArg(claim, "getOwnerName"), adminClaim ? "Administrator" : "Unknown");
            Object idObj = invokeNoArg(claim, "getID");
            String idSuffix = idObj != null
                    ? idObj.toString()
                    : world.getName() + "_" + Math.round(minX) + "_" + Math.round(minZ);
            String id = (subclaim ? "gp-sub-" : "gp-") + idSuffix;
            int area = (int) Math.min(Integer.MAX_VALUE, Math.round((maxX - minX) * (maxZ - minZ)));
            int subclaimCount = subclaim ? 0 : readChildren(claim).size();

            return new GriefPreventionClaimSnapshot(
                    id, new WorldRef(world.getUID(), world.getName()),
                    owner, adminClaim, subclaim,
                    minX, minZ, maxX, maxZ, refY,
                    area, subclaimCount
            );
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static Collection<?> readChildren(Object claim) {
        Object children = readField(claim, "children");
        if (children instanceof Collection<?> col) {
            return col;
        }
        return List.of();
    }

    private static @Nullable Object readField(Object target, String fieldName) {
        try {
            Field field = target.getClass().getField(fieldName);
            return field.get(target);
        } catch (ReflectiveOperationException ignored) {
            return null;
        }
    }
}
