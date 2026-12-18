package org.misqzy.controlmap.source.poi;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.misqzy.controlmap.core.model.WorldRef;
import org.misqzy.controlmap.source.poi.PoiCommandService.PoiCommandContext;
import org.misqzy.controlmap.source.poi.PoiCommandService.SenderSnapshot;
import org.misqzy.controlmap.source.poi.config.PoiCommandMessage;
import org.misqzy.controlmap.source.poi.config.PoiSettings;
import org.misqzy.controlmap.source.poi.model.PoiAction;
import org.misqzy.controlmap.source.poi.model.PoiIcon;
import org.misqzy.controlmap.source.poi.model.PoiRegistry;
import org.misqzy.controlmap.source.poi.model.PoiType;

class PoiCommandServiceTest {
    @Test
    void enforcesPermissionsLimitsNameLengthCooldownsAndManagesPoiLifecycle() {
        var statue = new PoiType(
                "statue", "controlmap.poi.type.statue", Map.of(), Set.of(), Set.of(),
                "Statue", Map.of("ru", "Статуя"),
                Map.of(
                        "default", new PoiIcon("default", "control-map/poi/statue.png", 16, 32, 32, 32),
                        "golden", new PoiIcon("golden", "control-map/poi/statue-gold.png", 16, 32, 32, 32)
                ),
                "default", "Statues", Map.of(), false, 50, 0, 0, 1, "<strong>{name}</strong>", Map.of()
        );
        var messages = new EnumMap<PoiCommandMessage, String>(PoiCommandMessage.class);
        for (PoiCommandMessage key : PoiCommandMessage.values()) {
            messages.put(key, key.fallback());
        }
        var settings = new PoiSettings(true, 10, 12, Set.of("world_the_end"), Set.of("en", "ru"),
                Map.of("statue", statue), messages);
        var registry = new PoiRegistry();
        List<String> sent = new ArrayList<>();
        int[] persisted = {0};

        var context = new PoiCommandContext() {
            @Override public PoiSettings settings() { return settings; }
            @Override public PoiRegistry registry() { return registry; }
            @Override public void send(CommandSender sender, String message) { sent.add(message); }
            @Override public void persistAndPublish() { persisted[0]++; }
            @Override public @Nullable WorldRef findWorld(String name) { return new WorldRef(UUID.randomUUID(), name); }
            @Override public boolean teleport(Player player, UUID worldUuid, String worldName, double x, double y, double z) { return true; }
        };

        var service = new PoiCommandService(context);
        UUID aliceId = UUID.randomUUID();
        UUID bobId = UUID.randomUUID();
        UUID worldId = UUID.randomUUID();

        Player alice = playerProxy(aliceId, "Alice", Set.of("controlmap.poi.type.statue"));
        Player bob = playerProxy(bobId, "Bob", Set.of("controlmap.poi.type.statue"));
        var aliceSnap = new SenderSnapshot(alice, aliceId, "Alice", worldId, "world", 10, 64, 20);

        // Name too long rejected (> 12 chars).
        service.create(aliceSnap, "statue", null, "VeryLongStatueName");
        assertTrue(sent.getLast().contains("12"));
        assertTrue(registry.all().isEmpty());

        // Valid creation with explicit icon succeeds.
        service.create(aliceSnap, "statue", "golden", "Hero");
        assertEquals(1, registry.all().size());
        assertEquals("golden", registry.find("statue-1").orElseThrow().iconId());
        assertEquals(1, persisted[0]);

        // Second creation hits maxPerPlayer = 1.
        service.create(aliceSnap, "statue", null, "Second");
        assertTrue(sent.getLast().contains("limit"));
        assertEquals(1, registry.all().size());

        // Bob cannot rename or delete Alice's POI without controlmap.poi.manage.others.
        service.rename(bob, "statue-1", "Hacked");
        assertTrue(sent.getLast().contains("permission"));
        assertEquals("Hero", registry.find("statue-1").orElseThrow().customName());

        // Alice sets Russian locale, changes icon, then deletes.
        service.locale(alice, "statue-1", "ru", "Герой");
        assertEquals("Герой", registry.find("statue-1").orElseThrow().locales().get("ru"));

        service.icon(alice, "statue-1", "default");
        assertEquals("default", registry.find("statue-1").orElseThrow().iconId());

        // Move blocked by 10s cooldown right after creation.
        service.moveToCoords(aliceSnap, "statue-1", 50, 70, 50, null);
        assertTrue(sent.getLast().contains("wait"));

        service.delete(alice, "statue-1");
        assertTrue(registry.all().isEmpty());
    }

    @Test
    void allowsListInfoTypesAndTabCompleteWithPerActionPermissionOnly() {
        var statue = new PoiType(
                "statue", "controlmap.poi.type.statue",
                Map.of(PoiAction.CREATE, "custom.statue.create"),
                Set.of(), Set.of(),
                "Statue", Map.of(),
                Map.of("default", new PoiIcon("default", "control-map/poi/statue.png", 16, 32, 32, 32),
                        "golden", new PoiIcon("golden", "control-map/poi/statue-gold.png", 16, 32, 32, 32)),
                "default", "Statues", Map.of(), false, 50, 0, 0, -1, "<strong>{name}</strong>", Map.of()
        );
        var messages = new EnumMap<PoiCommandMessage, String>(PoiCommandMessage.class);
        for (PoiCommandMessage key : PoiCommandMessage.values()) {
            messages.put(key, key.fallback());
        }
        var settings = new PoiSettings(true, 0, 64, Set.of(), Set.of("en", "ru"), Map.of("statue", statue), messages);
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
        Player creator = playerProxy(userId, "Creator", Set.of("custom.statue.create"));
        registry.tryCreate(statue, userId, "Creator", worldId, "world", 1, 64, 1, "Mine", "default", true);

        var service = new PoiCommandService(context);
        service.types(creator);
        assertTrue(sent.stream().anyMatch(msg -> msg.contains("statue")));

        sent.clear();
        service.list(creator, null);
        assertTrue(sent.stream().anyMatch(msg -> msg.contains("statue-1")));

        sent.clear();
        service.info(creator, "statue-1");
        assertTrue(sent.getLast().contains("statue-1"));

        var handler = new PoiCommandHandler(context);
        Command dummy = new Command("poi") {
            @Override public boolean execute(CommandSender sender, String commandLabel, String[] args) { return true; }
        };
        assertEquals(List.of("statue-1"), handler.onTabComplete(creator, dummy, "poi", new String[]{"info", "st"}));
        assertEquals(List.of("icon:default", "icon:golden"),
                handler.onTabComplete(creator, dummy, "poi", new String[]{"create", "statue", "icon:"}));
    }

    @Test
    void rejectsOutOfBoundsCoordsEscapesTagsAndRestrictsOrphanedMarkers() {
        var statue = new PoiType(
                "statue", "controlmap.poi.type.statue", Map.of(), Set.of(), Set.of(),
                "Statue", Map.of(),
                Map.of("default", new PoiIcon("default", "control-map/poi/statue.png", 16, 32, 32, 32)),
                "default", "Statues", Map.of(), false, 50, 0, 0, -1, "<strong>{name}</strong>", Map.of()
        );
        var messages = new EnumMap<PoiCommandMessage, String>(PoiCommandMessage.class);
        for (PoiCommandMessage key : PoiCommandMessage.values()) {
            messages.put(key, key.fallback());
        }
        var settings = new PoiSettings(true, 0, 64, Set.of(), Set.of("en"), Map.of("statue", statue), messages);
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
        var service = new PoiCommandService(context);
        UUID aliceId = UUID.randomUUID();
        UUID worldId = UUID.randomUUID();
        Player alice = playerProxy(aliceId, "Alice", Set.of("controlmap.poi.type.statue"));
        var snap = new SenderSnapshot(alice, aliceId, "Alice", worldId, "world", 10, 64, 20);

        // User-controlled '<' and placeholder syntax in name must be escaped / not re-expanded.
        service.create(snap, "statue", null, "<red>{id}");
        assertTrue(sent.getLast().contains("\\<red>{id}"));

        // Extreme coordinates are rejected on move.
        sent.clear();
        service.moveToCoords(snap, "statue-1", 1e300, 64, 0, null);
        assertEquals(10.0, registry.find("statue-1").orElseThrow().x());
        assertTrue(sent.getLast().contains("Usage:"));

        sent.clear();
        service.moveToCoords(snap, "statue-1", 10, 5000, 20, null);
        assertEquals(64.0, registry.find("statue-1").orElseThrow().y());

        // Orphaned marker (removed type) allows owner delete, denies owner move/rename.
        var orphan = new org.misqzy.controlmap.source.poi.model.PoiMarker(
                "oldtype-1", "oldtype", aliceId, "Alice", worldId, "world", 0, 64, 0,
                "default", "Old", null, Map.of(), 0L);
        assertTrue(PoiPermissions.canManage(alice, orphan, null, PoiAction.DELETE));
        assertTrue(!PoiPermissions.canManage(alice, orphan, null, PoiAction.MOVE));
        assertTrue(!PoiPermissions.canManage(alice, orphan, null, PoiAction.RENAME));
    }

    @Test
    void enforcesRegionProtectionBypassAndFiresPoiLifecycleEvents() {
        var statue = new PoiType(
                "statue", "controlmap.poi.type.statue", Map.of(), Set.of(), Set.of(),
                "Statue", Map.of(),
                Map.of("default", new PoiIcon("default", "control-map/poi/statue.png", 16, 32, 32, 32)),
                "default", "Statues", Map.of(), false, 50, 0, 0, -1, "<strong>{name}</strong>", Map.of()
        );
        var messages = new EnumMap<PoiCommandMessage, String>(PoiCommandMessage.class);
        for (PoiCommandMessage key : PoiCommandMessage.values()) {
            messages.put(key, key.fallback());
        }
        var settings = new PoiSettings(true, true, "auto", 0, 64, 160, true,
                Set.of(), Set.of("en"), Map.of("statue", statue), messages);
        var registry = new PoiRegistry();
        List<String> sent = new ArrayList<>();
        List<String> events = new ArrayList<>();
        boolean[] allowPlace = {false};
        String[] preCreateCancel = {null};

        var context = new PoiCommandContext() {
            @Override public PoiSettings settings() { return settings; }
            @Override public PoiRegistry registry() { return registry; }
            @Override public void send(CommandSender sender, String message) { sent.add(message); }
            @Override public void persistAndPublish() {}
            @Override public @Nullable WorldRef findWorld(String name) { return new WorldRef(UUID.randomUUID(), name); }
            @Override public boolean teleport(Player player, UUID worldUuid, String worldName, double x, double y, double z) { return true; }
            @Override public boolean canPlaceAt(Player player, UUID worldUuid, String worldName, double x, double y, double z) {
                return allowPlace[0];
            }
            @Override public @Nullable String firePreCreate(CommandSender actor, PoiType type, UUID worldUuid, String worldName,
                                                            double x, double y, double z, @Nullable String customName,
                                                            @Nullable String description, @Nullable String iconId) {
                return preCreateCancel[0];
            }
            @Override public void fireCreated(CommandSender actor, org.misqzy.controlmap.source.poi.model.PoiMarker marker, PoiType type) {
                events.add("created:" + marker.id());
            }
            @Override public void fireMoved(CommandSender actor, org.misqzy.controlmap.source.poi.model.PoiMarker previous,
                                            org.misqzy.controlmap.source.poi.model.PoiMarker updated) {
                events.add("moved:" + updated.id());
            }
            @Override public void fireDeleted(CommandSender actor, org.misqzy.controlmap.source.poi.model.PoiMarker marker) {
                events.add("deleted:" + marker.id());
            }
        };

        var service = new PoiCommandService(context);
        UUID uid = UUID.randomUUID();
        UUID wid = UUID.randomUUID();
        Player regular = playerProxy(uid, "Regular", Set.of("controlmap.poi.type.statue"));
        Player bypass = playerProxy(uid, "Bypass", Set.of("controlmap.poi.type.statue", "controlmap.poi.bypass.protection"));
        var regularSnap = new SenderSnapshot(regular, uid, "Regular", wid, "world", 10, 64, 20);
        var bypassSnap = new SenderSnapshot(bypass, uid, "Bypass", wid, "world", 10, 64, 20);

        // Blocked inside protected area for regular player.
        service.create(regularSnap, "statue", null, "Blocked");
        assertTrue(registry.all().isEmpty());
        assertTrue(sent.getLast().contains("protected"));

        // Custom pre-create cancellation reason stops creation even with bypass permission.
        preCreateCancel[0] = "Custom denial";
        service.create(bypassSnap, "statue", null, "Cancelled");
        assertTrue(registry.all().isEmpty());
        assertEquals("Custom denial", sent.getLast());

        // Allowed with bypass permission once pre-create succeeds -> fires created, moved, deleted events.
        preCreateCancel[0] = null;
        service.create(bypassSnap, "statue", null, "Allowed");
        assertEquals(1, registry.all().size());
        service.moveToCoords(bypassSnap, "statue-1", 20, 64, 30, null);
        service.delete(bypass, "statue-1");
        assertEquals(List.of("created:statue-1", "moved:statue-1", "deleted:statue-1"), events);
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
