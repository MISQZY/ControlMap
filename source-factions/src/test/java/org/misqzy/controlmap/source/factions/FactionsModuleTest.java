package org.misqzy.controlmap.source.factions;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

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

class FactionsModuleTest {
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

    record FakeFLoc(String worldName, long x, long z) {
        public String getWorldName() { return worldName; }
        public long getX() { return x; }
        public long getZ() { return z; }
    }

    static class FakeBoard {
        public Set<FakeFLoc> getAllClaims(Object faction) {
            return Set.of(new FakeFLoc("world", 0, 0), new FakeFLoc("world", 1, 0));
        }
    }

    @Test
    void skipsWildernessCapturesFactionsAndAppliesSpecialZoneColors() throws Exception {
        var settings = FactionsSettings.load(tempDir, STUB_LOC, Set.of());
        var renderer = new FactionsFrameRenderer(settings);
        var world = new WorldRef(UUID.randomUUID(), "world");
        var board = new FakeBoard();
        var method = FakeBoard.class.getMethod("getAllClaims", Object.class);

        Object wilderness = new Object() {
            public boolean isWilderness() { return true; }
        };
        assertNull(FactionsSourceBackend.captureFaction(wilderness, board, method, Map.of("world", world)));

        Object leader = new Object() {
            public String getName() { return "Kael"; }
        };
        Object normalFaction = new Object() {
            public boolean isWilderness() { return false; }
            public boolean isSafeZone() { return false; }
            public boolean isWarZone() { return false; }
            public String getId() { return "5"; }
            public String getTag() { return "§cCrimson"; }
            public String getDescription() { return "Iron vanguard"; }
            public Object getFPlayerAdmin() { return leader; }
            public List<Object> getFPlayers() { return List.of(leader, new Object()); }
            public double getPower() { return 18.0; }
            public double getPowerMax() { return 20.0; }
            public Object getHome() { return null; }
        };
        Object safeZone = new Object() {
            public boolean isWilderness() { return false; }
            public boolean isSafeZone() { return true; }
            public boolean isWarZone() { return false; }
            public String getId() { return "-1"; }
            public String getTag() { return "SafeZone"; }
            public String getDescription() { return ""; }
            public Object getFPlayerAdmin() { return null; }
            public List<Object> getFPlayers() { return List.of(); }
            public double getPower() { return 0.0; }
            public double getPowerMax() { return 0.0; }
            public Object getHome() { return null; }
        };

        var snapNormal = FactionsSourceBackend.captureFaction(normalFaction, board, method, Map.of("world", world));
        var snapSafe = FactionsSourceBackend.captureFaction(safeZone, board, method, Map.of("world", world));
        assertNotNull(snapNormal);
        assertNotNull(snapSafe);
        assertEquals("Crimson", snapNormal.tag());
        assertEquals("Kael", snapNormal.leader());
        assertEquals(2, snapNormal.totalChunks());

        var rendered = renderer.render(List.of(snapNormal, snapSafe));
        var areas = rendered.get(world).get(FactionsFrameRenderer.LAYER_ID).areas();
        assertEquals(2, areas.size());
        assertTrue(areas.get("fac-5").detailHtml().contains("Iron vanguard"));
        assertTrue(areas.get("fac-5").detailHtml().contains("18/20"));
        assertEquals(settings.safeZoneRgb(), areas.get("fac--1").lineColor().rgb());
        assertSame(rendered, renderer.render(List.of(snapSafe, snapNormal)));
    }
}
