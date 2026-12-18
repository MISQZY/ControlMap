package org.misqzy.controlmap.source.shops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.misqzy.controlmap.core.model.WorldRef;
import org.misqzy.controlmap.core.module.LocalizationBundle;

class ShopsModuleTest {
    @TempDir
    Path tempDir;

    private static final LocalizationBundle STUB_LOC = new LocalizationBundle() {
        @Override public String activeLocale() { return "en"; }
        @Override public Optional<String> findText(String key) { return Optional.empty(); }
        @Override public String text(String key, String fallback) { return fallback; }
        @Override public Map<String, String> translations(String key) { return Map.of(); }
        @Override public Map<String, String> section(String path) { return Map.of(); }
        @Override public Map<String, Map<String, String>> sectionTranslations(String path) { return Map.of(); }
    };

    @Test
    void filtersOutOfStockAndUnlimitedAndRendersShopPopups() throws Exception {
        Files.writeString(tempDir.resolve("config.yaml"), """
                show-out-of-stock: false
                hide-unlimited: true
                """);
        var settings = ShopsSettings.load(tempDir, STUB_LOC, Set.of());
        var renderer = new ShopsFrameRenderer(settings);
        var world = new WorldRef(UUID.randomUUID(), "world");

        var rendered = renderer.render(List.of(
                new ShopSnapshot("qs-1", "QuickShop", world, 10, 64, 20, "Alice", "Diamond Sword", 120.0,
                        ShopSnapshot.Mode.SELLING, 5, false),
                new ShopSnapshot("qs-2", "QuickShop", world, 12, 64, 20, "Bob", "Iron Ingot", 5.0,
                        ShopSnapshot.Mode.SELLING, 0, false),
                new ShopSnapshot("qs-3", "QuickShop", world, 14, 64, 20, "Admin", "Emerald", 10.0,
                        ShopSnapshot.Mode.BUYING, -1, true)
        ));

        var layer = rendered.get(world).get(ShopsFrameRenderer.LAYER_ID);
        assertNotNull(layer);
        assertEquals(1, layer.points().size());
        var point = layer.points().values().iterator().next();
        assertEquals("Diamond Sword · 120", point.label());
        assertTrue(point.detailHtml().contains("Alice"));
        assertTrue(point.detailHtml().contains("Selling"));
        assertEquals(45.5, ShopsSourceBackend.extractFirstNumber("B 45.5 : 10 S"), 0.01);
        assertEquals("Diamond Sword", ShopsSourceBackend.formatItemName(null, "DIAMOND_SWORD"));
        assertEquals("Super Blade", ShopsSourceBackend.formatItemName("§6Super Blade ", "DIAMOND_SWORD"));
    }

    @Test
    void persistsAndReloadsChestShopRegistry() throws Exception {
        var storage = new ChestShopStorage(tempDir, null);
        var world = new WorldRef(UUID.randomUUID(), "world.survival");
        String id = ShopsSourceBackend.chestShopId("world.survival", 10, 64, -20);
        assertEquals("cs-world_survival_10_64_-20", id);
        var entry = new ShopSnapshot(
                id, "ChestShop", world, 10, 64, -20,
                "Alice", "Diamond", 25.5, ShopSnapshot.Mode.SELLING, 12, false);
        storage.save(List.of(entry));
        assertTrue(Files.isRegularFile(tempDir.resolve("chestshops.yaml")));

        var loaded = storage.load();
        assertEquals(1, loaded.size());
        var restored = loaded.getFirst();
        assertEquals(id, restored.id());
        assertEquals("Alice", restored.owner());
        assertEquals("Diamond", restored.itemName());
        assertEquals(25.5, restored.price(), 0.001);
        assertEquals(ShopSnapshot.Mode.SELLING, restored.mode());
        assertEquals(12, restored.stock());
        assertEquals(world, restored.world());

        assertEquals(ShopSnapshot.Mode.BUYING, ShopsSourceBackend.parseChestShopPriceLine("10 S").mode());
        assertEquals(10.0, ShopsSourceBackend.parseChestShopPriceLine("10 S").price(), 0.001);
        assertEquals(ShopSnapshot.Mode.SELLING, ShopsSourceBackend.parseChestShopPriceLine("B 45.5 : 10 S").mode());
        assertEquals(45.5, ShopsSourceBackend.parseChestShopPriceLine("B 45.5 : 10 S").price(), 0.001);
        assertTrue(ShopsSourceBackend.isAdminShopOwner("Admin Shop"));
    }

    @Test
    void handlesUnknownStockBuyingSpaceQUserOptionalsAndChestShopFormats() throws Exception {
        // Unknown stock (-1) must NOT be hidden when show-out-of-stock: false and renders as '?'.
        Files.writeString(tempDir.resolve("config.yaml"), """
                show-out-of-stock: false
                """);
        var settings = ShopsSettings.load(tempDir, STUB_LOC, Set.of());
        var renderer = new ShopsFrameRenderer(settings);
        var world = new WorldRef(UUID.randomUUID(), "world");
        var unknownStockShop = new ShopSnapshot("cs-1", "ChestShop", world, 1, 64, 1,
                "Alice", "Oak Log", 5.0, ShopSnapshot.Mode.SELLING, -1, false);
        var emptyShop = new ShopSnapshot("qs-0", "QuickShop", world, 2, 64, 2,
                "Bob", "Dirt", 1.0, ShopSnapshot.Mode.SELLING, 0, false);
        var rendered = renderer.render(List.of(unknownStockShop, emptyShop));
        var points = rendered.get(world).get(ShopsFrameRenderer.LAYER_ID).points();
        assertEquals(1, points.size());
        assertTrue(points.values().iterator().next().detailHtml().contains("?"));
        org.junit.jupiter.api.Assertions.assertSame(rendered, renderer.render(List.of(emptyShop, unknownStockShop)));

        // QuickShop BUYING queries getRemainingSpace(), while failed reflection returns -1 (not 0).
        Object buyingShop = new Object() {
            public int getRemainingSpace() { return 18; }
            public int getRemainingStock() { return 0; }
        };
        assertEquals(18, ShopsSourceBackend.extractQuickShopStock(buyingShop, true));
        assertEquals(0, ShopsSourceBackend.extractQuickShopStock(buyingShop, false));
        assertEquals(-1, ShopsSourceBackend.extractQuickShopStock(new Object(), true));

        // QuickShop owner resolution handles raw UUID, QUser Optional getters, and avoids toString() leaks.
        UUID uid = UUID.randomUUID();
        var fromUuid = ShopsSourceBackend.resolveQuickShopOwner(uid, null);
        assertEquals(uid, fromUuid.uuid());
        assertEquals(null, fromUuid.name());

        Object qUser = new Object() {
            public Optional<String> getUsernameOptional() { return Optional.of("Steve"); }
            public Optional<UUID> getUniqueIdOptional() { return Optional.of(uid); }
            @Override public String toString() { return "QUserImpl@deadbeef"; }
        };
        var fromQUser = ShopsSourceBackend.resolveQuickShopOwner(qUser, null);
        assertEquals("Steve", fromQUser.name());
        assertEquals(uid, fromQUser.uuid());

        Object opaqueOwner = new Object() {
            @Override public String toString() { return "QUserImpl@should-not-leak"; }
        };
        var fromOpaque = ShopsSourceBackend.resolveQuickShopOwner(opaqueOwner, null);
        assertEquals(null, fromOpaque.name());

        // ChestShop price parsing with magnitude suffixes, commas, and Free.
        var sell10B = ShopsSourceBackend.parseChestShopPriceLine("S 10B");
        assertEquals(ShopSnapshot.Mode.BUYING, sell10B.mode());
        assertEquals(10_000_000_000.0, sell10B.price(), 1.0);

        var buyCommas = ShopsSourceBackend.parseChestShopPriceLine("B 1,250.50");
        assertEquals(ShopSnapshot.Mode.SELLING, buyCommas.mode());
        assertEquals(1250.5, buyCommas.price(), 0.001);

        var freeShop = ShopsSourceBackend.parseChestShopPriceLine("B Free");
        assertEquals(ShopSnapshot.Mode.SELLING, freeShop.mode());
        assertEquals(0.0, freeShop.price(), 0.001);

        assertEquals("Diamond Sword", ShopsSourceBackend.sanitizeChestShopItem("§bDiamond Sword#4f"));
    }
}
