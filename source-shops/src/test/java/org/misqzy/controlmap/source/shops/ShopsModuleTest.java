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
}
