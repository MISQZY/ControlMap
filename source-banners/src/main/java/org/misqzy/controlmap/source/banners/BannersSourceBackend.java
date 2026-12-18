package org.misqzy.controlmap.source.banners;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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
import org.bukkit.event.block.BlockFadeEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.LeavesDecayEvent;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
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
    private static final int MAX_LABEL_LENGTH = 64;
    private static final int MAX_DESCRIPTION_LENGTH = 160;
    private static final Pattern PLACEHOLDER_TOKEN = Pattern.compile("\\{([a-zA-Z0-9_-]+)}");
    private static final BlockFace[] SUPPORTED_NEIGHBORS = {
            BlockFace.UP, BlockFace.DOWN, BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST
    };
    static final String PERM_BANNER = "controlmap.banners.place";
    static final String PERM_SIGN = "controlmap.banners.sign";
    static final String PERM_BYPASS_LIMIT = "controlmap.banners.bypass.limit";
    static final String PERM_ADMIN = "controlmap.admin";

    private final Map<String, BannerMarker> registry = new ConcurrentHashMap<>();
    private final AtomicBoolean dirty = new AtomicBoolean(true);
    private volatile @Nullable SourceContext context;
    private volatile @Nullable BannersSettings settings;
    private volatile @Nullable BannerMarkerStore storage;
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
        BannerMarkerStore store = openStore(context, loaded);
        List<BannerMarker> loadedMarkers;
        try {
            loadedMarkers = store.load();
        } catch (IOException exception) {
            if (!(store instanceof BannerStorage)) {
                context.environment().logger().log(Level.WARNING,
                        "Could not connect to Banners storage (" + store.displayTarget() + "); falling back to banners.yaml",
                        exception);
                store = new BannerStorage(
                        context.moduleDirectory(),
                        context.environment().backupManager(),
                        context.environment().logger());
                loadedMarkers = store.load();
            } else {
                throw exception;
            }
        }
        registry.clear();
        for (BannerMarker marker : loadedMarkers) {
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
        BannerMarkerStore activeStore = storage;
        storage = null;
        if (activeStore != null) {
            activeStore.close();
        }
        registry.clear();
        settings = null;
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
        Player player = event.getPlayer();
        if (event.getHand() == EquipmentSlot.OFF_HAND) {
            ItemStack mainHand = player.getInventory().getItemInMainHand();
            if (mainHand.getType() == Material.FILLED_MAP || mainHand.getType() == Material.MAP) {
                return;
            }
        }
        Block block = event.getClickedBlock();
        ItemStack item = event.getItem();
        if (block == null || item == null || !Tag.BANNERS.isTagged(block.getType())) {
            return;
        }
        if (item.getType() != Material.FILLED_MAP && item.getType() != Material.MAP) {
            return;
        }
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
        String customName = extractNameableCustomName(block);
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
        String id = BannerMarker.blockId(block.getWorld().getName(), block.getX(), block.getY(), block.getZ());
        BannerMarker existing = registry.get(id);
        String[] lines = extractSignLines(event);
        if (lines.length == 0 || !cfg.matchesSignTag(stripColor(lines[0]))) {
            if (existing != null) {
                removeByBlock(block);
            }
            return;
        }
        String label = lines.length > 1 ? stripColor(lines[1]) : "";
        if (label.isBlank()) {
            if (existing != null) {
                removeByBlock(block);
            }
            return;
        }
        if (cfg.isWorldIgnored(block.getWorld().getName())) {
            return;
        }
        if (existing == null && !player.hasPermission(PERM_SIGN)) {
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
        scheduleAttachedCheck(List.of(broken));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockBurn(BlockBurnEvent event) {
        Block burned = event.getBlock();
        removeByBlock(burned);
        scheduleAttachedCheck(List.of(burned));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onLeavesDecay(LeavesDecayEvent event) {
        Block decayed = event.getBlock();
        removeByBlock(decayed);
        scheduleAttachedCheck(List.of(decayed));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockFade(BlockFadeEvent event) {
        Block faded = event.getBlock();
        removeByBlock(faded);
        scheduleAttachedCheck(List.of(faded));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityChangeBlock(EntityChangeBlockEvent event) {
        Block changed = event.getBlock();
        removeByBlock(changed);
        scheduleAttachedCheck(List.of(changed));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        removeBlocksAndCheckAttached(event.blockList());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        removeBlocksAndCheckAttached(event.blockList());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockFromTo(BlockFromToEvent event) {
        removeByBlock(event.getToBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent event) {
        removeBlocksAndCheckAttached(event.getBlocks());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent event) {
        removeBlocksAndCheckAttached(event.getBlocks());
    }

    private void removeBlocksAndCheckAttached(Collection<Block> blocks) {
        if (blocks.isEmpty() || registry.isEmpty()) {
            return;
        }
        boolean removedAny = false;
        for (Block block : blocks) {
            String id = BannerMarker.blockId(block.getWorld().getName(), block.getX(), block.getY(), block.getZ());
            if (registry.remove(id) != null) {
                removedAny = true;
            }
        }
        if (removedAny) {
            persistAndNotify();
        }
        scheduleAttachedCheck(blocks);
    }

    private void scheduleAttachedCheck(Collection<Block> supports) {
        if (registry.isEmpty() || supports.isEmpty()) {
            return;
        }
        SourceContext ctx = context;
        if (ctx == null) {
            return;
        }
        Map<World, Map<Long, Map<String, BannerMarker>>> byWorldAndChunk = null;
        for (Block support : supports) {
            World world = support.getWorld();
            String worldName = world.getName();
            for (BlockFace face : SUPPORTED_NEIGHBORS) {
                int nx = support.getX() + face.getModX();
                int ny = support.getY() + face.getModY();
                int nz = support.getZ() + face.getModZ();
                String neighborId = BannerMarker.blockId(worldName, nx, ny, nz);
                BannerMarker candidate = registry.get(neighborId);
                if (candidate != null) {
                    if (byWorldAndChunk == null) {
                        byWorldAndChunk = new HashMap<>(2);
                    }
                    long chunkKey = chunkKey(candidate.x() >> 4, candidate.z() >> 4);
                    byWorldAndChunk
                            .computeIfAbsent(world, ignored -> new HashMap<>(2))
                            .computeIfAbsent(chunkKey, ignored -> new LinkedHashMap<>(2))
                            .put(candidate.id(), candidate);
                }
            }
        }
        if (byWorldAndChunk == null) {
            return;
        }
        for (var worldEntry : byWorldAndChunk.entrySet()) {
            World world = worldEntry.getKey();
            for (var chunkEntry : worldEntry.getValue().entrySet()) {
                long key = chunkEntry.getKey();
                int chunkX = (int) (key >> 32);
                int chunkZ = (int) key;
                List<BannerMarker> toCheck = List.copyOf(chunkEntry.getValue().values());
                ctx.environment().runAtLocation(world, chunkX, chunkZ, () -> {
                    if (!active || !world.isChunkLoaded(chunkX, chunkZ)) {
                        return;
                    }
                    boolean removedAny = false;
                    for (BannerMarker marker : toCheck) {
                        if (!isBlockStillValid(world, marker) && registry.remove(marker.id()) != null) {
                            removedAny = true;
                        }
                    }
                    if (removedAny) {
                        persistAndNotify();
                    }
                });
            }
        }
    }

    private static long chunkKey(int chunkX, int chunkZ) {
        return (((long) chunkX) << 32) | (chunkZ & 0xffffffffL);
    }

    private void addMarker(Player player, BannerMarker.Kind kind, Block block,
                           String label, @Nullable String description, @Nullable String color) {
        BannersSettings cfg = settings;
        if (cfg == null) {
            return;
        }
        String clampedLabel = truncate(label, MAX_LABEL_LENGTH);
        String clampedDesc = description == null ? null : truncate(description, MAX_DESCRIPTION_LENGTH);
        String id = BannerMarker.blockId(block.getWorld().getName(), block.getX(), block.getY(), block.getZ());
        BannerMarker existing = registry.get(id);
        UUID ownerUuid = existing != null ? existing.ownerUuid() : player.getUniqueId();
        String ownerName = existing != null ? existing.ownerName() : player.getName();
        if (existing == null && cfg.maxPerPlayer() > 0 && !player.hasPermission(PERM_BYPASS_LIMIT)) {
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
                clampedLabel, clampedDesc, color, ownerUuid, ownerName
        );
        registry.put(id, marker);
        persistAndNotify();
        notifyPlayer(player, "banners.messages.added",
                "<fcolor:1>Added map marker <fcolor:2>{name}<fcolor:1>.",
                Map.of("name", clampedLabel));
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
        String template = ctx.localization().text(key, fallback);
        Matcher matcher = PLACEHOLDER_TOKEN.matcher(template);
        StringBuilder out = new StringBuilder(template.length());
        while (matcher.find()) {
            String value = placeholders.get(matcher.group(1));
            if (value == null) {
                matcher.appendReplacement(out, Matcher.quoteReplacement(matcher.group(0)));
            } else {
                String safe = value.replace("<", "\\<");
                matcher.appendReplacement(out, Matcher.quoteReplacement(safe));
            }
        }
        matcher.appendTail(out);
        ctx.environment().sendMessage(player, out.toString());
    }

    private void persistOnly() {
        if (!active) {
            return;
        }
        BannerMarkerStore store = storage;
        AsyncFileWriter writer = fileWriter;
        if (store == null || writer == null) {
            return;
        }
        List<BannerMarker> snapshot = registry.values().stream()
                .sorted(Comparator.comparing(BannerMarker::id))
                .toList();
        writer.submitLatest(() -> {
            try {
                store.save(snapshot);
            } catch (IOException exception) {
                var ctx = context;
                if (ctx != null) {
                    ctx.environment().logger().log(Level.WARNING, "Could not save " + store.displayTarget(), exception);
                }
            }
        });
    }

    private static BannerMarkerStore openStore(SourceContext context, BannersSettings loaded) {
        String effective = "auto".equals(loaded.storageBackend())
                ? context.database().type()
                : loaded.storageBackend();
        if ("mysql".equals(effective) || "mariadb".equals(effective)) {
            var db = context.database().isRemoteSql()
                    ? context.database()
                    : new org.misqzy.controlmap.core.config.DatabaseSettings(
                            effective, context.database().host(), context.database().port(),
                            context.database().database(), context.database().username(),
                            context.database().password(), context.database().useSsl(),
                            context.database().tablePrefix(), context.database().parameters());
            if (db.isRemoteDriverAvailable()) {
                return new RemoteSqlBannerStorage(
                        context.moduleDirectory(),
                        db,
                        context.environment().backupManager(),
                        context.environment().logger());
            }
            context.environment().logger().warning(
                    "Banners storage is configured as '" + effective + "', but no MariaDB/MySQL JDBC driver is available; falling back to banners.yaml.");
        }
        if ("sqlite".equals(effective)) {
            if (SqliteBannerStorage.isDriverAvailable()) {
                return new SqliteBannerStorage(
                        context.moduleDirectory(),
                        context.environment().backupManager(),
                        context.environment().logger());
            }
            context.environment().logger().warning(
                    "Banners storage is configured as 'sqlite', but org.sqlite.JDBC is not present on the server; falling back to banners.yaml.");
        }
        return new BannerStorage(
                context.moduleDirectory(),
                context.environment().backupManager(),
                context.environment().logger());
    }

    private void persistAndNotify() {
        if (!active) {
            return;
        }
        dirty.set(true);
        persistOnly();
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
                persistOnly();
            }
        }
        return new BannersCaptureSession(List.copyOf(registry.values()), fullDue);
    }

    private void scheduleFoliaPrune() {
        SourceContext ctx = context;
        if (ctx == null) {
            return;
        }
        Map<World, Map<Long, List<BannerMarker>>> grouped = new HashMap<>();
        for (BannerMarker marker : List.copyOf(registry.values())) {
            World world = resolveWorld(marker.world());
            if (world == null) {
                continue;
            }
            long key = chunkKey(marker.x() >> 4, marker.z() >> 4);
            grouped.computeIfAbsent(world, ignored -> new HashMap<>())
                    .computeIfAbsent(key, ignored -> new ArrayList<>(2))
                    .add(marker);
        }
        for (var worldEntry : grouped.entrySet()) {
            World world = worldEntry.getKey();
            for (var chunkEntry : worldEntry.getValue().entrySet()) {
                long key = chunkEntry.getKey();
                int chunkX = (int) (key >> 32);
                int chunkZ = (int) key;
                List<BannerMarker> markers = List.copyOf(chunkEntry.getValue());
                ctx.environment().runAtLocation(world, chunkX, chunkZ, () -> {
                    if (!active || !world.isChunkLoaded(chunkX, chunkZ)) {
                        return;
                    }
                    boolean removedAny = false;
                    for (BannerMarker marker : markers) {
                        if (!isBlockStillValid(world, marker) && registry.remove(marker.id()) != null) {
                            removedAny = true;
                        }
                    }
                    if (removedAny) {
                        persistAndNotify();
                    }
                });
            }
        }
    }

    private boolean pruneMissingLoadedBlocks() {
        boolean removed = false;
        for (var iterator = registry.values().iterator(); iterator.hasNext(); ) {
            BannerMarker marker = iterator.next();
            World world = resolveWorld(marker.world());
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

    private static @Nullable World resolveWorld(WorldRef ref) {
        World world = Bukkit.getWorld(ref.id());
        if (world != null) {
            return world;
        }
        return Bukkit.getWorld(ref.name());
    }

    private static String truncate(String text, int maxLength) {
        String stripped = text.strip();
        return stripped.length() <= maxLength ? stripped : stripped.substring(0, maxLength);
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

    @SuppressWarnings("deprecation") // Cross-server Bukkit API (Component getters are Paper-only).
    private static @Nullable String extractNameableCustomName(Block block) {
        if (block.getState() instanceof Nameable nameable) {
            String raw = nameable.getCustomName();
            if (raw != null) {
                String clean = stripColor(raw);
                return clean.isBlank() ? null : clean;
            }
        }
        return null;
    }

    @SuppressWarnings("deprecation") // Cross-server Bukkit API (Component lines are Paper-only).
    private static String[] extractSignLines(SignChangeEvent event) {
        return event.getLines();
    }

    @SuppressWarnings("deprecation") // Cross-server Bukkit API (Component displayName is Paper-only).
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
