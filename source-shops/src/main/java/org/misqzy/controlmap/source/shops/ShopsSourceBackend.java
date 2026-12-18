package org.misqzy.controlmap.source.shops;

import static org.misqzy.controlmap.core.util.ReflectiveAccess.invokeNoArg;
import static org.misqzy.controlmap.core.util.ReflectiveAccess.numberOrZero;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.OfflinePlayer;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Sign;
import org.bukkit.block.sign.Side;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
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
import org.misqzy.controlmap.core.module.SlicedCaptureSession;
import org.misqzy.controlmap.core.module.SourceContext;
import org.misqzy.controlmap.core.module.SourceRenderResult;
import org.misqzy.controlmap.core.util.AsyncFileWriter;
import org.misqzy.controlmap.core.util.PlayerNameCache;

/**
 * Reflectively reads player shops from QuickShop-Hikari (time-sliced) and persists ChestShop signs across restarts.
 */
final class ShopsSourceBackend implements Listener {
    private static final boolean FOLIA = detectFolia();

    private final AtomicBoolean dirty = new AtomicBoolean(true);
    private final Map<String, ShopSnapshot> chestShops = new ConcurrentHashMap<>();
    private final PlayerNameCache ownerNameCache = new PlayerNameCache();
    private volatile @Nullable SourceContext context;
    private volatile @Nullable ShopsSettings settings;
    private volatile @Nullable ChestShopStorage chestShopStorage;
    private volatile @Nullable AsyncFileWriter fileWriter;
    private volatile @Nullable ShopsFrameRenderer renderer;
    private volatile List<ShopSnapshot> lastCaptured = List.of();
    private volatile boolean active;

    void enable(SourceContext context) throws Exception {
        this.context = context;
        ShopsSettings loaded = ShopsSettings.load(
                context.moduleDirectory(),
                context.localization(),
                context.ignoredWorlds(),
                context.environment().backupManager(),
                context.environment().logger());
        ChestShopStorage store = new ChestShopStorage(
                context.moduleDirectory(),
                context.environment().backupManager(),
                context.environment().logger());
        chestShops.clear();
        for (ShopSnapshot saved : store.load()) {
            chestShops.put(saved.id(), saved);
        }
        this.settings = loaded;
        this.chestShopStorage = store;
        this.fileWriter = new AsyncFileWriter("Shops", context.environment().logger());
        this.renderer = new ShopsFrameRenderer(loaded);
        if (context.environment().pluginHandle() instanceof Plugin plugin) {
            for (Player online : Bukkit.getOnlinePlayers()) {
                ownerNameCache.put(online.getUniqueId(), online.getName());
            }
            Bukkit.getPluginManager().registerEvents(this, plugin);
            registerOptionalQuickShopEvents(plugin, context.environment().logger());
            registerOptionalChestShopEvents(plugin, context.environment().logger());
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
        chestShops.clear();
        ownerNameCache.clear();
        chestShopStorage = null;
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
        ownerNameCache.put(event.getPlayer().getUniqueId(), event.getPlayer().getName());
    }

    private record RawShopEntry(
            @Nullable ShopSnapshot ready,
            @Nullable String id,
            @Nullable WorldRef world,
            double x,
            double y,
            double z,
            @Nullable UUID ownerUuid,
            @Nullable String ownerName,
            @Nullable String displayName,
            @Nullable String materialName,
            double price,
            boolean buying,
            int stock,
            boolean unlimited
    ) {}

    @Nullable CaptureSession beginCapture(boolean includeMapData, boolean fullDue) {
        if (!includeMapData || renderer == null) {
            return null;
        }
        if (!dirty.getAndSet(false) && !fullDue) {
            return null;
        }
        Logger logger = context != null ? context.environment().logger() : Logger.getLogger("ControlMap-Shops");
        List<Object> rawItems = new ArrayList<>();
        collectRawQuickShops(rawItems, logger);
        if (fullDue && !chestShops.isEmpty()) {
            if (FOLIA) {
                scheduleFoliaChestShopPrune();
            } else if (pruneMissingChestShops()) {
                persistChestShopsAsync();
            }
        }
        rawItems.addAll(chestShops.values());
        return new SlicedCaptureSession<>(rawItems, item -> {
            if (item instanceof ShopSnapshot ready) {
                return new RawShopEntry(ready, null, null, 0, 0, 0, null, null, null, null, 0, false, 0, false);
            }
            return captureRawQuickShop(item);
        }, fullDue);
    }

    @SuppressWarnings("unchecked")
    SourceRenderResult processCapture(CapturedData captured) {
        if (renderer == null) {
            return new SourceRenderResult(Map.of(), 0, 0);
        }
        var data = (SlicedCaptureSession.ListCapturedData<RawShopEntry>) captured;
        List<ShopSnapshot> snapshots = new ArrayList<>(data.items().size());
        for (RawShopEntry raw : data.items()) {
            if (raw.ready() != null) {
                snapshots.add(raw.ready());
            } else if (raw.id() != null && raw.world() != null) {
                String owner = raw.ownerName();
                if ((owner == null || owner.isBlank()) && raw.ownerUuid() != null) {
                    owner = ownerNameCache.resolve(raw.ownerUuid(), id -> {
                        OfflinePlayer offline = Bukkit.getOfflinePlayer(id);
                        return offline.getName();
                    });
                }
                if (owner == null || owner.isBlank()) {
                    owner = "Unknown";
                }
                String itemName = formatItemName(raw.displayName(), raw.materialName());
                snapshots.add(new ShopSnapshot(
                        raw.id(), "QuickShop", raw.world(),
                        raw.x(), raw.y(), raw.z(),
                        owner, itemName, raw.price(),
                        raw.buying() ? ShopSnapshot.Mode.BUYING : ShopSnapshot.Mode.SELLING,
                        raw.stock(), raw.unlimited()
                ));
            }
        }
        List<ShopSnapshot> immutable = List.copyOf(snapshots);
        lastCaptured = immutable;
        var worlds = renderer.render(immutable);
        return new SourceRenderResult(worlds, immutable.size(), immutable.size());
    }

    List<String> debugCompletions() {
        return lastCaptured.stream().map(ShopSnapshot::id).sorted().toList();
    }

    Optional<DebugInfo> inspectDebug(String query) {
        for (ShopSnapshot shop : lastCaptured) {
            if (shop.id().equalsIgnoreCase(query) || shop.itemName().equalsIgnoreCase(query)) {
                var details = new LinkedHashMap<String, String>();
                details.put("provider", shop.provider());
                details.put("item", shop.itemName());
                details.put("price", Double.toString(shop.price()));
                details.put("mode", shop.mode().name());
                details.put("stock", shop.unlimited() ? "unlimited" : Integer.toString(shop.stock()));
                details.put("owner", shop.owner());
                details.put("world", shop.world().name());
                return Optional.of(new DebugInfo(shop.id(), ShopsSourceModule.ID, details));
            }
        }
        return Optional.empty();
    }

    private void collectRawQuickShops(List<Object> out, Logger logger) {
        Plugin qs = Bukkit.getPluginManager().getPlugin("QuickShop-Hikari");
        if (qs == null || !qs.isEnabled()) {
            qs = Bukkit.getPluginManager().getPlugin("QuickShop");
        }
        if (qs == null || !qs.isEnabled()) {
            return;
        }
        try {
            Class<?> apiClass = Class.forName("com.ghostchu.quickshop.api.QuickShopAPI");
            Object api = apiClass.getMethod("getInstance").invoke(null);
            Object manager = apiClass.getMethod("getShopManager").invoke(api);
            Object shopsObj = manager.getClass().getMethod("getAllShops").invoke(manager);
            if (shopsObj instanceof Collection<?> shops) {
                out.addAll(shops);
            }
        } catch (Throwable failure) {
            logger.log(Level.FINE, "Could not read QuickShop-Hikari shops", failure);
        }
    }

    private void registerOptionalQuickShopEvents(Plugin plugin, Logger logger) {
        if (!Bukkit.getPluginManager().isPluginEnabled("QuickShop-Hikari")
                && !Bukkit.getPluginManager().isPluginEnabled("QuickShop")) {
            return;
        }
        for (String eventClassName : List.of(
                "com.ghostchu.quickshop.api.event.ShopCreateEvent",
                "com.ghostchu.quickshop.api.event.ShopDeleteEvent",
                "com.ghostchu.quickshop.api.event.ShopPriceChangeEvent",
                "com.ghostchu.quickshop.api.event.ShopSuccessPurchaseEvent"
        )) {
            registerDynamicEvent(plugin, eventClassName, event -> triggerRefresh(), logger);
        }
    }

    /**
     * Minimal main-thread capture of a QuickShop instance: avoids OfflinePlayer disk lookups and string formatting.
     */
    private @Nullable RawShopEntry captureRawQuickShop(Object shop) {
        Object locObj = invokeNoArg(shop, "getLocation");
        if (!(locObj instanceof Location loc) || loc.getWorld() == null) {
            return null;
        }
        World world = loc.getWorld();
        Object idObj = invokeNoArg(shop, "getShopId");
        String id = "qs-" + (idObj != null ? idObj : loc.getBlockX() + "_" + loc.getBlockY() + "_" + loc.getBlockZ());

        UUID ownerUuid = null;
        String ownerName = null;
        Object ownerObj = invokeNoArg(shop, "getOwner");
        if (ownerObj != null) {
            Object name = invokeNoArg(ownerObj, "getUsername");
            if (name instanceof String s && !s.isBlank()) {
                ownerName = s;
            } else {
                Object uuidObj = invokeNoArg(ownerObj, "getUniqueId");
                if (uuidObj instanceof UUID uuid) {
                    ownerUuid = uuid;
                    ownerName = ownerNameCache.getCached(uuid);
                } else {
                    ownerName = ownerObj.toString();
                }
            }
        }

        String displayName = null;
        String materialName = null;
        Object itemObj = invokeNoArg(shop, "getItem");
        if (itemObj instanceof ItemStack stack) {
            ItemMeta meta = stack.getItemMeta();
            if (meta != null && meta.hasDisplayName()) {
                displayName = meta.getDisplayName();
            }
            materialName = stack.getType().name();
        }

        double price = numberOrZero(invokeNoArg(shop, "getPrice"));
        boolean buying = Boolean.TRUE.equals(invokeNoArg(shop, "isBuying"));
        boolean unlimited = Boolean.TRUE.equals(invokeNoArg(shop, "isUnlimited"));
        int stock = -1;
        try {
            stock = (int) numberOrZero(invokeNoArg(shop, "getRemainingStock"));
        } catch (Throwable ignored) {
            // On Folia, uncached getRemainingStock() may reject global-region thread access.
        }
        return new RawShopEntry(
                null, id, new WorldRef(world.getUID(), world.getName()),
                loc.getX(), loc.getY(), loc.getZ(),
                ownerUuid, ownerName, displayName, materialName,
                price, buying, stock, unlimited
        );
    }

    private void registerOptionalChestShopEvents(Plugin plugin, Logger logger) {
        if (!Bukkit.getPluginManager().isPluginEnabled("ChestShop")) {
            return;
        }
        registerDynamicEvent(plugin, "com.Acrobot.ChestShop.Events.ShopCreatedEvent", event -> {
            Object signObj = invokeNoArg(event, "getSign");
            if (signObj instanceof Sign sign) {
                Block block = sign.getBlock();
                Location loc = block.getLocation();
                World world = loc.getWorld();
                if (world != null) {
                    String id = chestShopId(world.getName(), loc.getBlockX(), loc.getBlockY(), loc.getBlockZ());
                    String[] lines = invokeNoArg(event, "getSignLines") instanceof String[] arr
                            ? arr : sign.getSide(Side.FRONT).getLines();
                    String owner = lines.length > 0 && !lines[0].isBlank() ? lines[0].strip() : "Shop";
                    String priceLine = lines.length > 2 ? lines[2].strip() : "0";
                    String itemLine = lines.length > 3 && !lines[3].isBlank() ? lines[3].strip() : "Item";
                    ChestShopPrice parsedPrice = parseChestShopPriceLine(priceLine);
                    boolean unlimited = isAdminShopOwner(owner);
                    chestShops.put(id, new ShopSnapshot(
                            id, "ChestShop", new WorldRef(world.getUID(), world.getName()),
                            loc.getX() + 0.5, loc.getY() + 0.5, loc.getZ() + 0.5,
                            owner, itemLine, parsedPrice.price(),
                            parsedPrice.mode(),
                            unlimited ? -1 : 1, unlimited
                    ));
                    persistChestShopsAsync();
                    triggerRefresh();
                }
            }
        }, logger);
        registerDynamicEvent(plugin, "com.Acrobot.ChestShop.Events.ShopDestroyedEvent", event -> {
            Object signObj = invokeNoArg(event, "getSign");
            if (signObj instanceof Sign sign) {
                Location loc = sign.getLocation();
                if (loc.getWorld() != null) {
                    String id = chestShopId(loc.getWorld().getName(), loc.getBlockX(), loc.getBlockY(), loc.getBlockZ());
                    if (chestShops.remove(id) != null) {
                        persistChestShopsAsync();
                        triggerRefresh();
                    }
                }
            }
        }, logger);
        registerDynamicEvent(plugin, "com.Acrobot.ChestShop.Events.TransactionEvent", event -> triggerRefresh(), logger);
    }

    private void persistChestShopsAsync() {
        ChestShopStorage store = chestShopStorage;
        AsyncFileWriter writer = fileWriter;
        if (store == null) {
            return;
        }
        Runnable writeTask = () -> {
            try {
                List<ShopSnapshot> snapshot = chestShops.values().stream()
                        .sorted(Comparator.comparing(ShopSnapshot::id))
                        .toList();
                store.save(snapshot);
            } catch (IOException exception) {
                var ctx = context;
                if (ctx != null) {
                    ctx.environment().logger().log(Level.WARNING, "Could not save chestshops.yaml", exception);
                }
            }
        };
        if (writer != null) {
            writer.submitLatest(writeTask);
        } else {
            writeTask.run();
        }
    }

    private void triggerRefresh() {
        dirty.set(true);
        var ctx = context;
        if (ctx != null) {
            ctx.requestRefresh().run();
        }
    }

    @SuppressWarnings("unchecked")
    private void registerDynamicEvent(Plugin plugin, String eventClassName,
                                      java.util.function.Consumer<Event> handler, Logger logger) {
        try {
            Class<? extends Event> eventClass = (Class<? extends Event>) Class.forName(eventClassName);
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

    private boolean pruneMissingChestShops() {
        return chestShops.values().removeIf(shop -> {
            World world = Bukkit.getWorld(shop.world().id());
            if (world == null) {
                return false;
            }
            int cx = (int) Math.floor(shop.x()) >> 4;
            int cz = (int) Math.floor(shop.z()) >> 4;
            if (!world.isChunkLoaded(cx, cz)) {
                return false;
            }
            Block block = world.getBlockAt((int) Math.floor(shop.x()), (int) Math.floor(shop.y()),
                    (int) Math.floor(shop.z()));
            return !Tag.ALL_SIGNS.isTagged(block.getType());
        });
    }

    private void scheduleFoliaChestShopPrune() {
        SourceContext ctx = context;
        if (ctx == null) {
            return;
        }
        for (ShopSnapshot shop : List.copyOf(chestShops.values())) {
            World world = Bukkit.getWorld(shop.world().id());
            if (world == null) {
                continue;
            }
            int bx = (int) Math.floor(shop.x());
            int by = (int) Math.floor(shop.y());
            int bz = (int) Math.floor(shop.z());
            ctx.environment().runAtLocation(world, bx >> 4, bz >> 4, () -> {
                if (!active || !world.isChunkLoaded(bx >> 4, bz >> 4)) {
                    return;
                }
                if (!Tag.ALL_SIGNS.isTagged(world.getBlockAt(bx, by, bz).getType())) {
                    if (chestShops.remove(shop.id()) != null) {
                        persistChestShopsAsync();
                        triggerRefresh();
                    }
                }
            });
        }
    }

    static String chestShopId(String world, int x, int y, int z) {
        String safeWorld = world.toLowerCase(Locale.ROOT).replace('.', '_').replace('/', '_');
        return "cs-" + safeWorld + "_" + x + "_" + y + "_" + z;
    }

    record ChestShopPrice(ShopSnapshot.Mode mode, double price) {}

    static ChestShopPrice parseChestShopPriceLine(@Nullable String rawLine) {
        if (rawLine == null || rawLine.isBlank()) {
            return new ChestShopPrice(ShopSnapshot.Mode.SELLING, 0.0);
        }
        String upper = rawLine.strip().toUpperCase(Locale.ROOT);
        boolean hasB = upper.contains("B");
        boolean hasS = upper.contains("S");
        // In ChestShop, "B <price>" means players BUY from the shop (shop is SELLING),
        // while "S <price>" means players SELL to the shop (shop is BUYING).
        if (hasS && !hasB) {
            return new ChestShopPrice(ShopSnapshot.Mode.BUYING, extractFirstNumber(upper));
        }
        if (hasB && hasS && upper.contains(":")) {
            for (String part : upper.split(":")) {
                if (part.contains("B")) {
                    return new ChestShopPrice(ShopSnapshot.Mode.SELLING, extractFirstNumber(part));
                }
            }
        }
        return new ChestShopPrice(ShopSnapshot.Mode.SELLING, extractFirstNumber(upper));
    }

    static boolean isAdminShopOwner(@Nullable String owner) {
        return owner != null && owner.strip().equalsIgnoreCase("Admin Shop");
    }

    static String formatItemName(@Nullable String displayName, @Nullable String materialName) {
        if (displayName != null && !displayName.isBlank()) {
            String stripped = displayName.replaceAll("§[0-9a-fk-orxA-FK-ORX]", "").strip();
            if (!stripped.isBlank()) {
                return stripped;
            }
        }
        if (materialName == null || materialName.isBlank()) {
            return "Item";
        }
        String raw = materialName.toLowerCase(Locale.ROOT).replace('_', ' ');
        StringBuilder pretty = new StringBuilder(raw.length());
        boolean cap = true;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            pretty.append(cap ? Character.toUpperCase(c) : c);
            cap = c == ' ';
        }
        return pretty.toString();
    }

    static double extractFirstNumber(String raw) {
        var matcher = java.util.regex.Pattern.compile("([0-9]+(?:\\.[0-9]+)?)").matcher(raw);
        if (matcher.find()) {
            try {
                return Double.parseDouble(matcher.group(1));
            } catch (NumberFormatException ignored) {
            }
        }
        return 0.0;
    }

    private static boolean detectFolia() {
        try {
            Class.forName("io.papermc.paper.threadedregions.RegionizedServer");
            return true;
        } catch (ClassNotFoundException ignored) {
            return false;
        }
    }
}
