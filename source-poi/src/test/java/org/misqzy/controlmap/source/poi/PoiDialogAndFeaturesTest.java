package org.misqzy.controlmap.source.poi;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.misqzy.controlmap.core.model.WorldRef;
import org.misqzy.controlmap.source.poi.PoiCommandService.PoiCommandContext;
import org.misqzy.controlmap.source.poi.PoiCommandService.SenderSnapshot;
import org.misqzy.controlmap.source.poi.PoiDialogSpec.Backend;
import org.misqzy.controlmap.source.poi.PoiDialogSpec.ConfirmScreen;
import org.misqzy.controlmap.source.poi.PoiDialogSpec.MultiActionScreen;
import org.misqzy.controlmap.source.poi.PoiDialogSpec.Screen;
import org.misqzy.controlmap.source.poi.config.PoiCommandMessage;
import org.misqzy.controlmap.source.poi.config.PoiSettings;
import org.misqzy.controlmap.source.poi.config.PoiStorage;
import org.misqzy.controlmap.source.poi.model.PoiIcon;
import org.misqzy.controlmap.source.poi.model.PoiMarker;
import org.misqzy.controlmap.source.poi.model.PoiRegistry;
import org.misqzy.controlmap.source.poi.model.PoiType;
import org.misqzy.controlmap.source.poi.render.PoiFrameRenderer;

class PoiDialogAndFeaturesTest {
    @TempDir
    Path tempDir;

    @Test
    void supportsDescriptionsStorageRenderingPaginatedListAndVaultFees() throws Exception {
        var statue = new PoiType(
                "statue", "controlmap.poi.type.statue", Map.of(), Set.of(), Set.of(),
                "Statue", Map.of(),
                Map.of("default", new PoiIcon("default", "control-map/poi/statue.png", 16, 32, 32, 32),
                        "golden", new PoiIcon("golden", "control-map/poi/statue-gold.png", 16, 32, 32, 32)),
                "default", "Statues", Map.of(), false, 50, 0, 0, -1,
                "<strong>{name}</strong>{{#description}}<br>{description}{{/description}}", Map.of(),
                50.0, 25.0
        );
        var messages = defaultMessages();
        var settings = new PoiSettings(true, true, 0, 64, 40, Set.of(), Set.of("en", "ru"),
                Map.of("statue", statue), messages);
        var registry = new PoiRegistry();
        List<String> sent = new ArrayList<>();
        double[] balance = {40.0};

        var context = new PoiCommandContext() {
            @Override public PoiSettings settings() { return settings; }
            @Override public PoiRegistry registry() { return registry; }
            @Override public void send(CommandSender sender, String message) { sent.add(message); }
            @Override public void persistAndPublish() {}
            @Override public @Nullable WorldRef findWorld(String name) { return new WorldRef(UUID.randomUUID(), name); }
            @Override public boolean teleport(Player player, UUID worldUuid, String worldName, double x, double y, double z) { return true; }
            @Override public boolean hasFunds(Player player, double amount) { return balance[0] >= amount; }
            @Override public boolean chargePlayer(Player player, double amount) {
                if (balance[0] < amount) return false;
                balance[0] -= amount;
                return true;
            }
            @Override public void refundPlayer(Player player, double amount) { balance[0] += amount; }
            @Override public String formatMoney(double amount) { return "$" + (int) amount; }
        };

        var service = new PoiCommandService(context);
        UUID aliceId = UUID.randomUUID();
        UUID worldId = UUID.randomUUID();
        Player alice = playerProxy(aliceId, "Alice", Set.of("controlmap.poi.type.statue"));
        var snap = new SenderSnapshot(alice, aliceId, "Alice", worldId, "world", 10, 64, 20);

        // Insufficient funds ($40 < $50) blocks creation.
        service.create(snap, "statue", null, "Hero", "Great monument");
        assertTrue(registry.all().isEmpty());
        assertTrue(sent.getLast().contains("$50"));

        // With enough balance, creation deducts fee and stores description.
        balance[0] = 100.0;
        service.create(snap, "statue", "golden", "Hero", "Great monument");
        assertEquals(50.0, balance[0], 0.01);
        PoiMarker created = registry.find("statue-1").orElseThrow();
        assertEquals("Great monument", created.description());

        // Description renders into popup and persists cleanly to pois.yaml.
        var rendered = new PoiFrameRenderer(settings).render(registry.all());
        var point = rendered.get(new WorldRef(worldId, "world")).get("poi.statue").points().values().iterator().next();
        assertEquals("<strong>Hero</strong><br>Great monument", point.detailHtml());

        var storage = new PoiStorage(tempDir);
        storage.save(registry.all());
        assertEquals("Great monument", storage.load().getFirst().description());

        // Clearing description removes it.
        service.setDescription(alice, "statue-1", "clear");
        assertNull(registry.find("statue-1").orElseThrow().description());

        // Pagination: create 9 more markers (total 10), verify page 1 = 8 + next hint, page 2 = 2.
        Player freeAdmin = playerProxy(aliceId, "Alice",
                Set.of("controlmap.poi.type.statue", "controlmap.poi.bypass.cost"));
        var freeSnap = new SenderSnapshot(freeAdmin, aliceId, "Alice", worldId, "world", 10, 64, 20);
        for (int i = 0; i < 9; i++) {
            service.create(freeSnap, "statue", null, "Marker " + i, null);
        }
        sent.clear();
        service.list(freeAdmin, "statue", "Alice", 1);
        assertTrue(sent.getFirst().contains("page 1/2"));
        assertTrue(sent.getLast().contains("/poi list statue owner:alice 2"));

        sent.clear();
        service.list(freeAdmin, "statue", "Alice", 2);
        assertTrue(sent.getFirst().contains("page 2/2"));
        assertEquals(3, sent.size()); // header + 2 entries
    }

    @Test
    void buildsDialogsRunsCallbacksAndFallsBackToTextWhenUnavailable() {
        var statue = new PoiType(
                "statue", "controlmap.poi.type.statue", Map.of(), Set.of(), Set.of(),
                "Statue", Map.of(),
                Map.of("default", new PoiIcon("default", "control-map/poi/statue.png", 16, 32, 32, 32),
                        "golden", new PoiIcon("golden", "control-map/poi/statue-gold.png", 16, 32, 32, 32)),
                "default", "Statues", Map.of(), false, 50, 0, 0, -1, "<strong>{name}</strong>", Map.of()
        );
        var settings = new PoiSettings(true, true, 0, 64, 160, Set.of(), Set.of("en", "ru"),
                Map.of("statue", statue), defaultMessages());
        var registry = new PoiRegistry();
        List<String> sent = new ArrayList<>();
        var context = new PoiCommandContext() {
            @Override public PoiSettings settings() { return settings; }
            @Override public PoiRegistry registry() { return registry; }
            @Override public void send(CommandSender sender, String message) { sent.add(message); }
            @Override public void persistAndPublish() {}
            @Override public @Nullable WorldRef findWorld(String name) { return new WorldRef(UUID.randomUUID(), name); }
            @Override public boolean teleport(Player player, UUID worldUuid, String worldName, double x, double y, double z) { return true; }
        };

        UUID userId = UUID.randomUUID();
        UUID worldId = UUID.randomUUID();
        Player player = playerProxy(userId, "Steve", Set.of("controlmap.poi.type.statue", "controlmap.poi.tp"));
        registry.tryCreate(statue, userId, "Steve", worldId, "world", 5, 64, 10, "Old", "Old desc", "default", true);

        var shownScreen = new AtomicReference<Screen>();
        Backend mockBackend = new Backend() {
            @Override public String name() { return "test"; }
            @Override public boolean isSupported(Player p) { return true; }
            @Override public boolean show(Player p, Screen screen) {
                shownScreen.set(screen);
                return true;
            }
        };

        var service = new PoiCommandService(context);
        var ui = new PoiDialogUi(context, service, List.of(mockBackend));
        assertTrue(ui.openMainMenu(player));
        var main = assertInstanceOf(MultiActionScreen.class, shownScreen.get());
        assertInstanceOf(PoiDialogSpec.ItemBody.class, main.body().getFirst());
        assertEquals(2, main.columns());
        assertTrue(main.exitAction() == null);

        // Open edit form and trigger callback -> updates both name and description!
        assertTrue(ui.openEditForm(player, "statue-1"));
        var edit = assertInstanceOf(MultiActionScreen.class, shownScreen.get());
        assertTrue(((PoiDialogSpec.TextField) edit.inputs().get(1)).isMultiline());
        assertEquals("§6§lHi§r§r", PoiDialogSpec.toLegacy("<gold><bold>Hi</bold></gold>"));
        assertEquals("a \\<b\\>", PoiDialogSpec.escapeMiniMessage("a <b>").replace(">", "\\>"));
        edit.actions().getFirst().callback().accept(player, Map.of("name", "Renamed", "description", "New Note"));
        PoiMarker updated = registry.find("statue-1").orElseThrow();
        assertEquals("Renamed", updated.customName());
        assertEquals("New Note", updated.description());

        // Open delete confirmation dialog and verify callback deletes marker.
        assertTrue(ui.openDeleteConfirm(player, "statue-1"));
        var confirm = assertInstanceOf(ConfirmScreen.class, shownScreen.get());
        confirm.yesAction().callback().accept(player, Map.of());
        assertTrue(registry.all().isEmpty());

        // Empty list & types views still build valid non-empty MultiActionScreens.
        assertTrue(ui.openList(player, 1));
        var emptyList = assertInstanceOf(MultiActionScreen.class, shownScreen.get());
        assertFalse(emptyList.actions().isEmpty());

        assertTrue(ui.openTypesView(player));
        var typesScreen = assertInstanceOf(MultiActionScreen.class, shownScreen.get());
        assertFalse(typesScreen.actions().isEmpty());

        // Automatic fallback to text commands when Dialog backend is unsupported.
        Backend unsupportedBackend = new Backend() {
            @Override public String name() { return "none"; }
            @Override public boolean isSupported(Player p) { return false; }
            @Override public boolean show(Player p, Screen screen) { return false; }
        };
        var fallbackHandler = new PoiCommandHandler(context, new PoiDialogUi(context, service, List.of(unsupportedBackend)));
        Command dummy = new Command("poi") {
            @Override public boolean execute(CommandSender sender, String commandLabel, String[] args) { return true; }
        };
        sent.clear();
        fallbackHandler.onCommand(player, dummy, "poi", new String[]{});
        assertFalse(sent.isEmpty());
        assertTrue(sent.getLast().contains("/poi"));

        sent.clear();
        fallbackHandler.onCommand(player, dummy, "poi", new String[]{"menu"});
        assertTrue(sent.stream().anyMatch(m -> m.contains("Dialog UI is not available")));
        assertNotNull(sent.getLast());

        // Blank /poi desc <id> and /poi locale <id> <locale> clear fields cleanly (proxy/command dialog mode).
        String secondId = registry.tryCreate(statue, userId, "Steve", worldId, "world", 5, 64, 10,
                "Arch", "Old note", "default", true).orElseThrow().id();
        fallbackHandler.onCommand(player, dummy, "poi", new String[]{"locale", secondId, "ru", "Арка"});
        assertEquals("Арка", registry.find(secondId).orElseThrow().locales().get("ru"));
        fallbackHandler.onCommand(player, dummy, "poi", new String[]{"locale", secondId, "ru"});
        assertNull(registry.find(secondId).orElseThrow().locales().get("ru"));
        fallbackHandler.onCommand(player, dummy, "poi", new String[]{"desc", secondId});
        assertNull(registry.find(secondId).orElseThrow().description());

        // Dialog mode normalization supports proxy/command/text modes cleanly.
        assertEquals("command", PoiSettings.normalizeDialogMode("proxy"));
        assertEquals("text", PoiSettings.normalizeDialogMode("off"));
        var textOnlySettings = new PoiSettings(true, true, "text", 0, 64, 160,
                Set.of(), Set.of("en"), Map.of("statue", statue), defaultMessages());
        assertFalse(textOnlySettings.effectiveDialogsEnabled());
        var proxySettings = new PoiSettings(true, true, "proxy", 0, 64, 160,
                Set.of(), Set.of("en"), Map.of("statue", statue), defaultMessages());
        assertTrue(proxySettings.effectiveDialogsEnabled());
        assertTrue(proxySettings.preferCommandDialogs());

        // Trailing backslash in MiniMessage helpers must not throw StringIndexOutOfBoundsException.
        assertEquals("foo\\", PoiDialogSpec.stripTags("foo\\"));
        assertEquals("foo\\", PoiDialogSpec.toLegacy("foo\\"));
        assertEquals("a <gold>b", PoiDialogSpec.stripTags(PoiDialogSpec.escapeMiniMessage("a <gold>b")));
    }

    @Test
    void doesNotChargeOrEmitChargedMessageWhenEconomyUnavailableAndValidatesIconPaths() {
        var statue = new PoiType(
                "statue", "controlmap.poi.type.statue", Map.of(), Set.of(), Set.of(),
                "Statue", Map.of(),
                Map.of("default", new PoiIcon("default", "control-map/poi/statue.png", 16, 32, 32, 32)),
                "default", "Statues", Map.of(), false, 50, 0, 0, -1, "<strong>{name}</strong>", Map.of(),
                50.0, 25.0
        );
        var settings = new PoiSettings(true, true, 0, 64, 160, Set.of(), Set.of("en"),
                Map.of("statue", statue), defaultMessages());
        var registry = new PoiRegistry();
        List<String> sent = new ArrayList<>();
        var context = new PoiCommandContext() {
            @Override public PoiSettings settings() { return settings; }
            @Override public PoiRegistry registry() { return registry; }
            @Override public void send(CommandSender sender, String message) { sent.add(message); }
            @Override public void persistAndPublish() {}
            @Override public @Nullable WorldRef findWorld(String name) { return new WorldRef(UUID.randomUUID(), name); }
            @Override public boolean teleport(Player player, UUID worldUuid, String worldName, double x, double y, double z) { return true; }
            @Override public boolean isEconomyAvailable() { return false; }
        };
        UUID uid = UUID.randomUUID();
        UUID wid = UUID.randomUUID();
        Player player = playerProxy(uid, "Alex", Set.of("controlmap.poi.type.statue"));
        var snap = new SenderSnapshot(player, uid, "Alex", wid, "world", 1, 64, 1);

        new PoiCommandService(context).create(snap, "statue", null, "FreeStatue", null);
        assertEquals(1, registry.all().size());
        assertFalse(sent.stream().anyMatch(m -> m.toLowerCase().contains("charged")));

        // Query / fragment / traversal icon paths must be rejected.
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> PoiSettings.normalizeIconPath("control-map/poi/a.png?x=1"));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> PoiSettings.normalizeIconPath("control-map/poi/a.png#frag"));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> PoiSettings.normalizeIconPath("../escape.png"));
    }

    private static Map<PoiCommandMessage, String> defaultMessages() {
        var map = new EnumMap<PoiCommandMessage, String>(PoiCommandMessage.class);
        for (PoiCommandMessage key : PoiCommandMessage.values()) {
            map.put(key, key.fallback());
        }
        return map;
    }

    private static Player playerProxy(UUID uuid, String name, Set<String> permissions) {
        return (Player) Proxy.newProxyInstance(
                Player.class.getClassLoader(),
                new Class<?>[]{Player.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getUniqueId" -> uuid;
                    case "getName" -> name;
                    case "hasPermission" -> args != null && args.length == 1 && permissions.contains(String.valueOf(args[0]));
                    default -> null;
                });
    }
}
