package org.misqzy.controlmap.source.banners;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Nameable;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.sign.Side;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;
import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.model.IconSpec;
import org.misqzy.controlmap.core.model.LayerDescriptor;
import org.misqzy.controlmap.core.model.WorldRef;
import org.misqzy.controlmap.core.module.CaptureSession;
import org.misqzy.controlmap.core.module.CapturedData;
import org.misqzy.controlmap.core.module.DebugInfo;
import org.misqzy.controlmap.core.module.SourceContext;
import org.misqzy.controlmap.core.module.SourceRenderResult;
import org.misqzy.controlmap.core.util.AsyncFileWriter;

/**
 * Tracks named banners and [map] signs placed in-world, persists them to banners.yaml,
 * and cleans up markers automatically when blocks are broken or exploded.
 */
final class BannersSourceBackend implements Listener {
    private static final boolean FOLIA = detectFolia();
    private static final BlockFace[] SUPPORTED_NEIGHBORS = {
            BlockFace.UP, BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST
    };
    static final String PERM_BANNER = "controlmap.banners.place";
    static final String PERM_SIGN = "controlmap.banners.sign";
    static final String PERM_BYPASS_LIMIT = "controlmap.banners.bypass.limit";
    static final String PERM_ADMIN = "controlmap.admin";

    private final Map<String, BannerMarker> registry = new ConcurrentHashMap<>();
    private final AtomicBoolean dirty = new AtomicBoolean(true);
    private volatile @Nullable SourceContext context;
    private volatile @Nullable BannersSettings settings;
    private volatile @Nullable BannerStorage storage;
    private volatile @Nullable AsyncFileWriter fileWriter;
    private volatile @Nullable BannersFrameRenderer renderer;
    private volatile boolean active;

    void enable(SourceContext context) throws Exception {
        this.context = context;
        BannersSettings loaded = BannersSettings.load(
                context.moduleDirectory(),
                context.localization(),
                context.ignoredWorlds(),
                context.environment().backupManager(),
                context.environment().logger());
        BannerStorage store = new BannerStorage(
                context.moduleDirectory(),
                context.environment().backupManager(),
                context.environment().logger());
        registry.clear();
        for (BannerMarker marker : store.load()) {
            registry.put(marker.id(), marker);
        }
        this.settings = loaded;
        this.storage = store;
        this.fileWriter = new AsyncFileWriter("Banners", context.environment().logger());
        this.renderer = new BannersFrameRenderer(loaded);
        if (context.environment().pluginHandle() instanceof Plugin plugin) {
            Bukkit.getPluginManager().registerEvents(this, plugin);
        }
        this.dirty.set(true);
        this.active = true;
    }

    void disable() {
        active = false;
        HandlerList.unregisterAll(this);
        var writer = fileWriter;
        fileWriter = null;
        if (writer != null) {
            writer.flushAndClose();
        }
        registry.clear();
        settings = null;
        storage = null;
        renderer = null;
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
    public void onBlockPlace(BlockPlaceEvent event) {
        BannersSettings cfg = settings;
        if (cfg == null || !cfg.bannersEnabled()) {
            return;
        }
        Block block = event.getBlockPlaced();
        if (!Tag.BANNERS.isTagged(block.getType())) {
            return;
        }
        Player player = event.getPlayer();
        if (!player.hasPermission(PERM_BANNER) || cfg.isWorldIgnored(block.getWorld().getName())) {
            return;
        }
        String customName = extractItemDisplayName(event.getItemInHand());
        if (cfg.requireCustomBannerName() && customName == null) {
            return;
        }
        String color = extractBannerColor(block.getType());
        String label = customName != null ? customName : defaultBannerLabel(color);
        addMarker(player, BannerMarker.Kind.BANNER, block, label, null, color);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerInteract(PlayerInteractEvent event) {
        BannersSettings cfg = settings;
        if (cfg == null || !cfg.bannersEnabled() || event.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        if (event.getHand() != EquipmentSlot.HAND && event.getHand() != EquipmentSlot.OFF_HAND) {
            return;
        }
        Block block = event.getClickedBlock();
        ItemStack item = event.getItem();
        if (block == null || item == null || !Tag.BANNERS.isTagged(block.getType())) {
            return;
        }
        if (item.getType() != Material.FILLED_MAP && item.getType() != Material.MAP) {
            return;
        }
        Player player = event.getPlayer();
        if (!player.hasPermission(PERM_BANNER) || cfg.isWorldIgnored(block.getWorld().getName())) {
            return;
        }
        String id = BannerMarker.blockId(block.getWorld().getName(), block.getX(), block.getY(), block.getZ());
        BannerMarker existing = registry.get(id);
        if (existing != null) {
            if (!existing.ownerUuid().equals(player.getUniqueId()) && !player.hasPermission(PERM_ADMIN)) {
                return;
            }
            BannerMarker removed = removeByBlock(block);
            if (removed != null) {
                notifyPlayer(player, "banners.messages.removed",
                        "<fcolor:1>Removed map marker <fcolor:2>{name}<fcolor:1>.",
                        Map.of("name", removed.label()));
            }
            return;
        }
        String customName = block.getState() instanceof Nameable nameable && nameable.getCustomName() != null
                ? stripColor(nameable.getCustomName())
                : null;
        String color = extractBannerColor(block.getType());
        String label = customName != null && !customName.isBlank() ? customName : defaultBannerLabel(color);
        addMarker(player, BannerMarker.Kind.BANNER, block, label, null, color);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSignChange(SignChangeEvent event) {
        BannersSettings cfg = settings;
        if (cfg == null || !cfg.signsEnabled() || event.getSide() == Side.BACK) {
            return;
        }
        Block block = event.getBlock();
        Player player = event.getPlayer();
        if (!player.hasPermission(PERM_SIGN) || cfg.isWorldIgnored(block.getWorld().getName())) {
            return;
        }
        String[] lines = event.getLines();
        if (lines.length == 0 || !cfg.matchesSignTag(stripColor(lines[0]))) {
            removeByBlock(block);
            return;
        }
        String label = lines.length > 1 ? stripColor(lines[1]) : "";
        if (label.isBlank()) {
            removeByBlock(block);
            return;
        }
        List<String> descParts = new ArrayList<>();
        for (int i = 2; i < lines.length; i++) {
            String part = stripColor(lines[i]);
            if (!part.isBlank()) {
                descParts.add(part);
            }
        }
        String desc = descParts.isEmpty() ? null : String.join(" ", descParts);
        addMarker(player, BannerMarker.Kind.SIGN, block, label, desc, null);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        Block broken = event.getBlock();
        removeByBlock(broken);
        scheduleAttachedCheck(broken);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockBurn(BlockBurnEvent event) {
        Block burned = event.getBlock();
        removeByBlock(burned);
        scheduleAttachedCheck(burned);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        for (Block block : event.blockList()) {
            removeByBlock(block);
            scheduleAttachedCheck(block);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        for (Block block : event.blockList()) {
            removeByBlock(block);
            scheduleAttachedCheck(block);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockFromTo(BlockFromToEvent event) {
        removeByBlock(event.getToBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent event) {
        for (Block block : event.getBlocks()) {
            removeByBlock(block);
            scheduleAttachedCheck(block);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent event) {
        for (Block block : event.getBlocks()) {
            removeByBlock(block);
            scheduleAttachedCheck(block);
        }
    }

    private void scheduleAttachedCheck(Block support) {
        if (registry.isEmpty()) {
            return;
        }
        SourceContext ctx = context;
        if (ctx == null) {
            return;
        }
        World world = support.getWorld();
        String worldName = world.getName();
        List<BannerMarker> adjacent = null;
        for (BlockFace face : SUPPORTED_NEIGHBORS) {
            String neighborId = BannerMarker.blockId(worldName,
                    support.getX() + face.getModX(),
                    support.getY() + face.getModY(),
                    support.getZ() + face.getModZ());
            BannerMarker candidate = registry.get(neighborId);
            if (candidate != null) {
                if (adjacent == null) {
                    adjacent = new ArrayList<>(2);
                }
                adjacent.add(candidate);
            }
        }
        if (adjacent == null) {
            return;
        }
        List<BannerMarker> toCheck = adjacent;
        ctx.environment().runAtLocation(world, support.getX() >> 4, support.getZ() >> 4, () -> {
            if (!active) {
                return;
            }
            boolean removedAny = false;
            for (BannerMarker marker : toCheck) {
                if (!world.isChunkLoaded(marker.x() >> 4, marker.z() >> 4)) {
                    continue;
                }
                if (!isBlockStillValid(world, marker) && registry.remove(marker.id()) != null) {
                    removedAny = true;
                }
            }
            if (removedAny) {
                persistAndNotify();
            }
        });
    }

    private void addMarker(Player player, BannerMarker.Kind kind, Block block,
                           String label, @Nullable String description, @Nullable String color) {
        BannersSettings cfg = settings;
        if (cfg == null) {
            return;
        }
        String id = BannerMarker.blockId(block.getWorld().getName(), block.getX(), block.getY(), block.getZ());
        if (!registry.containsKey(id) && cfg.maxPerPlayer() > 0 && !player.hasPermission(PERM_BYPASS_LIMIT)) {
            long owned = registry.values().stream()
                    .filter(m -> m.ownerUuid().equals(player.getUniqueId()))
                    .count();
            if (owned >= cfg.maxPerPlayer()) {
                notifyPlayer(player, "banners.messages.limit-reached",
                        "<fcolor:1>You have reached the limit of <fcolor:2>{limit} <fcolor:1>map banner/sign markers.",
                        Map.of("limit", Integer.toString(cfg.maxPerPlayer())));
                return;
            }
        }
        World world = block.getWorld();
        var marker = new BannerMarker(
                id, kind, new WorldRef(world.getUID(), world.getName()),
                block.getX(), block.getY(), block.getZ(),
                label, description, color, player.getUniqueId(), player.getName()
        );
        registry.put(id, marker);
        persistAndNotify();
        notifyPlayer(player, "banners.messages.added",
                "<fcolor:1>Added map marker <fcolor:2>{name}<fcolor:1>.",
                Map.of("name", label));
    }

    private @Nullable BannerMarker removeByBlock(Block block) {
        String id = BannerMarker.blockId(block.getWorld().getName(), block.getX(), block.getY(), block.getZ());
        BannerMarker removed = registry.remove(id);
        if (removed != null) {
            persistAndNotify();
        }
        return removed;
    }

    private void notifyPlayer(Player player, String key, String fallback, Map<String, String> placeholders) {
        var ctx = context;
        if (ctx == null) {
            return;
        }
        String text = ctx.localization().text(key, fallback);
        for (var entry : placeholders.entrySet()) {
            text = text.replace("{" + entry.getKey() + "}", entry.getValue());
        }
        ctx.environment().sendMessage(player, text);
    }

    private void persistAndNotify() {
        dirty.set(true);
        BannerStorage store = storage;
        AsyncFileWriter writer = fileWriter;
        if (store != null) {
            Runnable writeTask = () -> {
                try {
                    List<BannerMarker> snapshot = registry.values().stream()
                            .sorted(Comparator.comparing(BannerMarker::id))
                            .toList();
                    store.save(snapshot);
                } catch (IOException exception) {
                    var ctx = context;
                    if (ctx != null) {
                        ctx.environment().logger().log(Level.WARNING, "Could not save banners.yaml", exception);
                    }
                }
            };
            if (writer != null) {
                writer.submitLatest(writeTask);
            } else {
                writeTask.run();
            }
        }
        var ctx = context;
        if (ctx != null) {
            ctx.requestRefresh().run();
        }
    }

    @Nullable CaptureSession beginCapture(boolean includeMapData, boolean fullDue) {
        if (!includeMapData || renderer == null) {
            return null;
        }
        if (!dirty.getAndSet(false) && !fullDue) {
            return null;
        }
        if (fullDue && !registry.isEmpty()) {
            if (FOLIA) {
                scheduleFoliaPrune();
            } else if (pruneMissingLoadedBlocks()) {
                persistAndNotify();
            }
        }
        return new BannersCaptureSession(List.copyOf(registry.values()), fullDue);
    }

    private void scheduleFoliaPrune() {
        SourceContext ctx = context;
        if (ctx == null) {
            return;
        }
        for (BannerMarker marker : List.copyOf(registry.values())) {
            World world = Bukkit.getWorld(marker.world().id());
            if (world == null) {
                continue;
            }
            ctx.environment().runAtLocation(world, marker.x() >> 4, marker.z() >> 4, () -> {
                if (!active || !world.isChunkLoaded(marker.x() >> 4, marker.z() >> 4)) {
                    return;
                }
                if (!isBlockStillValid(world, marker) && registry.remove(marker.id()) != null) {
                    persistAndNotify();
                }
            });
        }
    }

    private boolean pruneMissingLoadedBlocks() {
        boolean removed = false;
        for (var iterator = registry.values().iterator(); iterator.hasNext(); ) {
            BannerMarker marker = iterator.next();
            World world = Bukkit.getWorld(marker.world().id());
            if (world == null || !world.isChunkLoaded(marker.x() >> 4, marker.z() >> 4)) {
                continue;
            }
            if (!isBlockStillValid(world, marker)) {
                iterator.remove();
                removed = true;
            }
        }
        return removed;
    }

    private static boolean isBlockStillValid(World world, BannerMarker marker) {
        Block block = world.getBlockAt(marker.x(), marker.y(), marker.z());
        return marker.kind() == BannerMarker.Kind.BANNER
                ? Tag.BANNERS.isTagged(block.getType())
                : Tag.ALL_SIGNS.isTagged(block.getType());
    }

    SourceRenderResult processCapture(CapturedData captured) {
        if (renderer == null) {
            return new SourceRenderResult(Map.of(), 0, 0);
        }
        var data = (BannersCapturedData) captured;
        var worlds = renderer.render(data.markers());
        return new SourceRenderResult(worlds, data.markers().size(), data.markers().size());
    }

    List<String> debugCompletions() {
        return registry.keySet().stream().sorted().toList();
    }

    Optional<DebugInfo> inspectDebug(String query) {
        for (BannerMarker marker : registry.values()) {
            if (marker.id().equalsIgnoreCase(query) || marker.label().equalsIgnoreCase(query)) {
                var details = new LinkedHashMap<String, String>();
                details.put("kind", marker.kind().name());
                details.put("label", marker.label());
                details.put("world", marker.world().name());
                details.put("coords", marker.x() + ", " + marker.y() + ", " + marker.z());
                if (marker.color() != null) {
                    details.put("color", marker.color());
                }
                details.put("owner", marker.ownerName());
                return Optional.of(new DebugInfo(marker.id(), BannersSourceModule.ID, details));
            }
        }
        return Optional.empty();
    }

    static @Nullable String extractItemDisplayName(@Nullable ItemStack item) {
        if (item == null) {
            return null;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta == null || !meta.hasDisplayName()) {
            return null;
        }
        String clean = stripColor(meta.getDisplayName());
        return clean.isBlank() ? null : clean;
    }

    static String extractBannerColor(Material material) {
        String name = material.name();
        name = name.replace("_WALL_BANNER", "").replace("_BANNER", "");
        return name.toLowerCase(Locale.ROOT);
    }

    private String defaultBannerLabel(String color) {
        BannersSettings cfg = settings;
        if (cfg != null) {
            String colorLabel = cfg.colorLabels().get(color);
            String kindLabel = cfg.kindLabels().getOrDefault("banner", "Banner");
            if (colorLabel != null && !colorLabel.isBlank()) {
                return colorLabel + " " + kindLabel;
            }
        }
        String pretty = color.replace('_', ' ');
        return pretty.isEmpty() ? "Banner" : Character.toUpperCase(pretty.charAt(0)) + pretty.substring(1) + " Banner";
    }

    private static String stripColor(@Nullable String text) {
        if (text == null) {
            return "";
        }
        return text.replaceAll("§[0-9a-fk-orxA-FK-ORX]", "").strip();
    }

    private static boolean detectFolia() {
        try {
            Class.forName("io.papermc.paper.threadedregions.RegionizedServer");
            return true;
        } catch (ClassNotFoundException ignored) {
            return false;
        }
    }

    private record BannersCapturedData(List<BannerMarker> markers, boolean full) implements CapturedData {
        @Override
        public int scannedEntities() {
            return markers.size();
        }
    }

    private record BannersCaptureSession(List<BannerMarker> markers, boolean full) implements CaptureSession {
        @Override
        public boolean advance(int maxEntries, long deadlineNanos) {
            return true;
        }

        @Override
        public CapturedData finish() {
            return new BannersCapturedData(markers, full);
        }
    }
}
