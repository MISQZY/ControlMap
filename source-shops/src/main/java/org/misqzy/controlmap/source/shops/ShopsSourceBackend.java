package org.misqzy.controlmap.source.shops;

import static org.misqzy.controlmap.core.util.ReflectiveAccess.invokeNoArg;
import static org.misqzy.controlmap.core.util.ReflectiveAccess.numberOrZero;

import java.io.IOException;
import java.lang.reflect.Method;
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
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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
    private static final Pattern COLOR_CODES = Pattern.compile("§[0-9a-fk-orxA-FK-ORX]");
    private static final Pattern CHESTSHOP_ITEM_HASH = Pattern.compile("#[A-Za-z0-9]+$");
    private static final Pattern CHESTSHOP_SEGMENT = Pattern.compile(
            "^\\s*(?:([BS])\\s+(.+)|(.+?)\\s+([BS]))\\s*$", Pattern.CASE_INSENSITIVE);
    private static final Pattern NUMBER_WITH_SUFFIX = Pattern.compile(
            "([0-9][0-9,]*(?:\\.[0-9]+)?)([KMBT])?", Pattern.CASE_INSENSITIVE);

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
        chestShopStorage = null;
        chestShops.clear();
        ownerNameCache.clear();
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
        for (String apiClassName : List.of(
                "com.ghostchu.quickshop.api.QuickShopAPI",
                "org.maxgamer.quickshop.api.QuickShopAPI"
        )) {
            try {
                Class<?> apiClass = Class.forName(apiClassName);
                Object api = apiClass.getMethod("getInstance").invoke(null);
                if (api == null) {
                    continue;
                }
                Object manager = apiClass.getMethod("getShopManager").invoke(api);
                if (manager == null) {
                    continue;
                }
                Object shopsObj = manager.getClass().getMethod("getAllShops").invoke(manager);
                if (shopsObj instanceof Collection<?> shops) {
                    out.addAll(shops);
                    return;
                }
            } catch (ClassNotFoundException ignored) {
            } catch (Throwable failure) {
                logger.log(Level.FINE, "Could not read QuickShop shops via " + apiClassName, failure);
            }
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
                "com.ghostchu.quickshop.api.event.ShopPriceEvent",
                "com.ghostchu.quickshop.api.event.ShopSuccessPurchaseEvent",
                "com.ghostchu.quickshop.api.event.ShopTypeChangeEvent",
                "com.ghostchu.quickshop.api.event.ShopOwnershipTransferEvent",
                "com.ghostchu.quickshop.api.event.ShopItemChangeEvent",
                "com.ghostchu.quickshop.api.event.ShopUnlimitedStatusEvent",
                "org.maxgamer.quickshop.api.event.ShopCreateEvent",
                "org.maxgamer.quickshop.api.event.ShopDeleteEvent",
                "org.maxgamer.quickshop.api.event.ShopPriceChangeEvent",
                "org.maxgamer.quickshop.api.event.ShopSuccessPurchaseEvent"
        )) {
            registerDynamicEvent(plugin, eventClassName, event -> triggerRefresh(), logger);
        }
    }

    record ResolvedOwner(@Nullable UUID uuid, @Nullable String name) {}

    static ResolvedOwner resolveQuickShopOwner(@Nullable Object ownerObj, @Nullable PlayerNameCache cache) {
        if (ownerObj == null) {
            return new ResolvedOwner(null, null);
        }
        if (ownerObj instanceof UUID uuid) {
            return new ResolvedOwner(uuid, cache != null ? cache.getCached(uuid) : null);
        }
        if (ownerObj instanceof String str) {
            String clean = stripColor(str);
            return new ResolvedOwner(null, clean.isBlank() ? null : clean);
        }
        String name = extractStringProperty(ownerObj, "getUsernameOptional", "getUsername", "getDisplay");
        UUID uuid = extractUuidProperty(ownerObj, "getUniqueIdOptional", "getUniqueId");
        if ((name == null || name.isBlank()) && uuid != null && cache != null) {
            name = cache.getCached(uuid);
        }
        return new ResolvedOwner(uuid, name != null && !name.isBlank() ? stripColor(name) : null);
    }

    private static @Nullable String extractStringProperty(Object target, String... methodNames) {
        for (String method : methodNames) {
            Object raw = unwrapOptional(invokeNoArg(target, method));
            if (raw instanceof String s && !s.isBlank()) {
                return s;
            }
        }
        return null;
    }

    private static @Nullable UUID extractUuidProperty(Object target, String... methodNames) {
        for (String method : methodNames) {
            Object raw = unwrapOptional(invokeNoArg(target, method));
            if (raw instanceof UUID u) {
                return u;
            }
        }
        return null;
    }

    private static @Nullable Object unwrapOptional(@Nullable Object value) {
        if (value instanceof Optional<?> opt) {
            return opt.orElse(null);
        }
        return value;
    }

    static int extractQuickShopStock(Object shop, boolean buying) {
        try {
            Object raw = invokeNoArg(shop, buying ? "getRemainingSpace" : "getRemainingStock");
            if (raw instanceof Number num) {
                return num.intValue();
            }
        } catch (Throwable ignored) {
            // On Folia, uncached stock/space queries may reject global-region thread access.
        }
        return -1;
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

        ResolvedOwner owner = resolveQuickShopOwner(invokeNoArg(shop, "getOwner"), ownerNameCache);

        String displayName = null;
        String materialName = null;
        Object itemObj = invokeNoArg(shop, "getItem");
        if (itemObj instanceof ItemStack stack) {
            displayName = extractItemDisplayName(stack);
            materialName = stack.getType().name();
        }

        double rawPrice = numberOrZero(invokeNoArg(shop, "getPrice"));
        double price = Double.isFinite(rawPrice) ? Math.max(0.0, rawPrice) : 0.0;
        boolean buying = Boolean.TRUE.equals(invokeNoArg(shop, "isBuying"));
        boolean unlimited = Boolean.TRUE.equals(invokeNoArg(shop, "isUnlimited"));
        int stock = unlimited ? -1 : extractQuickShopStock(shop, buying);
        return new RawShopEntry(
                null, id, new WorldRef(world.getUID(), world.getName()),
                loc.getBlockX() + 0.5, loc.getBlockY() + 0.5, loc.getBlockZ() + 0.5,
                owner.uuid(), owner.name(), displayName, materialName,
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
                String[] lines = invokeNoArg(event, "getSignLines") instanceof String[] arr
                        ? arr : extractFrontSignLines(sign);
                if (upsertChestShopFromSign(sign, lines)) {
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
        registerDynamicEvent(plugin, "com.Acrobot.ChestShop.Events.TransactionEvent", event -> {
            Object signObj = invokeNoArg(event, "getSign");
            if (signObj instanceof Sign sign) {
                if (upsertChestShopFromSign(sign, extractFrontSignLines(sign))) {
                    persistChestShopsAsync();
                }
            }
            triggerRefresh();
        }, logger);
    }

    private boolean upsertChestShopFromSign(Sign sign, String[] lines) {
        Block block = sign.getBlock();
        Location loc = block.getLocation();
        World world = loc.getWorld();
        if (world == null) {
            return false;
        }
        String id = chestShopId(world.getName(), loc.getBlockX(), loc.getBlockY(), loc.getBlockZ());
        String rawOwner = lines.length > 0 ? stripColor(lines[0]) : "";
        String owner = rawOwner.isBlank() ? "Shop" : rawOwner;
        String priceLine = lines.length > 2 ? stripColor(lines[2]) : "0";
        String itemLine = sanitizeChestShopItem(lines.length > 3 ? lines[3] : null);
        ChestShopPrice parsedPrice = parseChestShopPriceLine(priceLine);
        boolean unlimited = isAdminShopOwner(owner);
        ShopSnapshot snapshot = new ShopSnapshot(
                id, "ChestShop", new WorldRef(world.getUID(), world.getName()),
                loc.getBlockX() + 0.5, loc.getBlockY() + 0.5, loc.getBlockZ() + 0.5,
                owner, itemLine, parsedPrice.price(),
                parsedPrice.mode(),
                -1, unlimited
        );
        ShopSnapshot previous = chestShops.put(id, snapshot);
        return !snapshot.equals(previous);
    }

    static String sanitizeChestShopItem(@Nullable String rawItemLine) {
        String clean = stripColor(rawItemLine);
        if (clean.isBlank()) {
            return "Item";
        }
        clean = CHESTSHOP_ITEM_HASH.matcher(clean).replaceFirst("").strip();
        return clean.isBlank() ? "Item" : clean;
    }

    private void persistChestShopsAsync() {
        if (!active) {
            return;
        }
        ChestShopStorage store = chestShopStorage;
        AsyncFileWriter writer = fileWriter;
        if (store == null || writer == null) {
            return;
        }
        List<ShopSnapshot> snapshot = chestShops.values().stream()
                .sorted(Comparator.comparing(ShopSnapshot::id))
                .toList();
        writer.submitLatest(() -> {
            try {
                store.save(snapshot);
            } catch (IOException exception) {
                var ctx = context;
                if (ctx != null) {
                    ctx.environment().logger().log(Level.WARNING, "Could not save chestshops.yaml", exception);
                }
            }
        });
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

    private boolean pruneMissingChestShops() {
        return chestShops.values().removeIf(shop -> {
            World world = resolveWorld(shop.world());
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
        Map<World, Map<Long, List<ShopSnapshot>>> grouped = new HashMap<>();
        for (ShopSnapshot shop : List.copyOf(chestShops.values())) {
            World world = resolveWorld(shop.world());
            if (world == null) {
                continue;
            }
            int cx = (int) Math.floor(shop.x()) >> 4;
            int cz = (int) Math.floor(shop.z()) >> 4;
            long chunkKey = (((long) cx) << 32) | (cz & 0xffffffffL);
            grouped.computeIfAbsent(world, ignored -> new HashMap<>())
                    .computeIfAbsent(chunkKey, ignored -> new ArrayList<>(2))
                    .add(shop);
        }
        for (var worldEntry : grouped.entrySet()) {
            World world = worldEntry.getKey();
            for (var chunkEntry : worldEntry.getValue().entrySet()) {
                long key = chunkEntry.getKey();
                int cx = (int) (key >> 32);
                int cz = (int) key;
                List<ShopSnapshot> batch = List.copyOf(chunkEntry.getValue());
                ctx.environment().runAtLocation(world, cx, cz, () -> {
                    if (!active || !world.isChunkLoaded(cx, cz)) {
                        return;
                    }
                    boolean removedAny = false;
                    for (ShopSnapshot shop : batch) {
                        int bx = (int) Math.floor(shop.x());
                        int by = (int) Math.floor(shop.y());
                        int bz = (int) Math.floor(shop.z());
                        if (!Tag.ALL_SIGNS.isTagged(world.getBlockAt(bx, by, bz).getType())) {
                            if (chestShops.remove(shop.id()) != null) {
                                removedAny = true;
                            }
                        }
                    }
                    if (removedAny) {
                        persistChestShopsAsync();
                        triggerRefresh();
                    }
                });
            }
        }
    }

    private static @Nullable World resolveWorld(WorldRef ref) {
        World world = Bukkit.getWorld(ref.id());
        return world != null ? world : Bukkit.getWorld(ref.name());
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
        String clean = stripColor(rawLine);
        Double buyPrice = null;
        Double sellPrice = null;
        for (String segment : clean.split(":")) {
            Matcher matcher = CHESTSHOP_SEGMENT.matcher(segment);
            if (!matcher.matches()) {
                continue;
            }
            String flag = matcher.group(1) != null ? matcher.group(1) : matcher.group(4);
            String amountText = matcher.group(1) != null ? matcher.group(2) : matcher.group(3);
            double parsedAmount = parseChestShopAmount(amountText);
            // In ChestShop, "B <price>" means players BUY from the shop (shop is SELLING),
            // while "S <price>" means players SELL to the shop (shop is BUYING).
            if (flag.equalsIgnoreCase("B")) {
                buyPrice = parsedAmount;
            } else if (flag.equalsIgnoreCase("S")) {
                sellPrice = parsedAmount;
            }
        }
        if (buyPrice != null) {
            return new ChestShopPrice(ShopSnapshot.Mode.SELLING, buyPrice);
        }
        if (sellPrice != null) {
            return new ChestShopPrice(ShopSnapshot.Mode.BUYING, sellPrice);
        }
        return new ChestShopPrice(ShopSnapshot.Mode.SELLING, extractFirstNumber(clean));
    }

    private static double parseChestShopAmount(@Nullable String amountText) {
        if (amountText == null || amountText.isBlank()) {
            return 0.0;
        }
        if (amountText.strip().equalsIgnoreCase("FREE")) {
            return 0.0;
        }
        return extractFirstNumber(amountText);
    }

    static boolean isAdminShopOwner(@Nullable String owner) {
        if (owner == null || owner.isBlank()) {
            return false;
        }
        String clean = stripColor(owner);
        try {
            Class<?> signClass = Class.forName("com.Acrobot.ChestShop.Signs.ChestShopSign");
            Method method = signClass.getMethod("isAdminShop", String.class);
            Object result = method.invoke(null, clean);
            if (result instanceof Boolean b) {
                return b;
            }
        } catch (Throwable ignored) {
        }
        return clean.equalsIgnoreCase("Admin Shop");
    }

    static String formatItemName(@Nullable String displayName, @Nullable String materialName) {
        if (displayName != null && !displayName.isBlank()) {
            String stripped = stripColor(displayName);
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
        Matcher matcher = NUMBER_WITH_SUFFIX.matcher(raw);
        if (matcher.find()) {
            try {
                String digits = matcher.group(1).replace(",", "");
                double base = Double.parseDouble(digits);
                String suffix = matcher.group(2);
                if (suffix != null) {
                    base *= switch (suffix.toUpperCase(Locale.ROOT)) {
                        case "K" -> 1_000.0;
                        case "M" -> 1_000_000.0;
                        case "B" -> 1_000_000_000.0;
                        case "T" -> 1_000_000_000_000.0;
                        default -> 1.0;
                    };
                }
                return Double.isFinite(base) && base >= 0.0 ? base : 0.0;
            } catch (NumberFormatException ignored) {
            }
        }
        return 0.0;
    }

    @SuppressWarnings("deprecation") // Cross-server Bukkit API (Component displayName is Paper-only).
    private static @Nullable String extractItemDisplayName(ItemStack stack) {
        ItemMeta meta = stack.getItemMeta();
        return meta != null && meta.hasDisplayName() ? meta.getDisplayName() : null;
    }

    @SuppressWarnings("deprecation") // Cross-server Bukkit API (Component sign lines are Paper-only).
    private static String[] extractFrontSignLines(Sign sign) {
        return sign.getSide(Side.FRONT).getLines();
    }

    private static String stripColor(@Nullable String text) {
        if (text == null) {
            return "";
        }
        return COLOR_CODES.matcher(text).replaceAll("").strip();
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
