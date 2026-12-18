package org.misqzy.controlmap.source.lands;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.bukkit.Location;
import org.bukkit.World;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.misqzy.controlmap.core.model.WorldRef;
import org.misqzy.controlmap.core.module.LocalizationBundle;

class LandsModuleTest {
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
    void capturesLandsReflectivelyAndMergesChunksIntoPolygons() throws Exception {
        var settings = LandsSettings.load(tempDir, STUB_LOC, Set.of());
        var renderer = new LandsFrameRenderer(settings);
        UUID worldId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        World worldProxy = (World) Proxy.newProxyInstance(
                World.class.getClassLoader(),
                new Class<?>[]{World.class},
                (p, m, a) -> switch (m.getName()) {
                    case "getUID" -> worldId;
                    case "getName" -> "world";
                    default -> null;
                });

        record FakeChunk(int x, int z) {
            public int getX() { return x; }
            public int getZ() { return z; }
        }
        Object fakeContainer = new Object() {
            public World getWorld() { return worldProxy; }
            public List<FakeChunk> getChunks() { return List.of(new FakeChunk(0, 0), new FakeChunk(1, 0)); }
        };
        Object fakeNation = new Object() {
            public String getName() { return "§6Valoria"; }
        };
        Object fakeLand = new Object() {
            public int getId() { return 7; }
            public String getName() { return "§aRivendell"; }
            public UUID getOwnerUID() { return ownerId; }
            public Object getNation() { return fakeNation; }
            public Set<UUID> getTrustedPlayers() { return Set.of(ownerId, UUID.randomUUID()); }
            public double getBalance() { return 1250.0; }
            public List<Object> getContainers() { return List.of(fakeContainer); }
            public Location getSpawn() { return new Location(worldProxy, 8, 70, 8); }
        };

        var raw = LandsSourceBackend.captureRawLand(fakeLand, null);
        assertNotNull(raw);
        assertEquals("land-7", raw.id());
        assertEquals("Rivendell", raw.name());
        assertEquals("Valoria", raw.nation());
        assertEquals(2, raw.totalChunks());
        assertEquals(2, raw.memberCount());

        var worldRef = new WorldRef(worldId, "world");
        var snap = new LandSnapshot(raw.id(), raw.name(), "Alice", raw.nation(),
                raw.memberCount(), raw.totalChunks(), raw.balance(), raw.chunksByWorld(), raw.spawnByWorld());
        var rendered = renderer.render(List.of(snap));
        var layer = rendered.get(worldRef).get(LandsFrameRenderer.LAYER_ID);
        assertNotNull(layer);
        var area = layer.areas().get("land-7");
        assertNotNull(area);
        assertEquals(1, area.footprints().size()); // two adjacent chunks merged into 1 rectangle
        assertTrue(area.detailHtml().contains("Valoria"));
        assertTrue(area.detailHtml().contains("Alice"));
        assertSame(rendered, renderer.render(List.of(snap)));
    }
}
