package org.misqzy.controlmap.source.husktowns;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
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

class HuskTownsModuleTest {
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
    void capturesHuskTownsClaimsAppliesTownRgbColorAndMergesChunks() throws Exception {
        var settings = HuskTownsSettings.load(tempDir, STUB_LOC, Set.of());
        var renderer = new HuskTownsFrameRenderer(settings);
        var world = new WorldRef(UUID.randomUUID(), "world");
        UUID mayorId = UUID.randomUUID();

        record FakeChunk(int x, int z) {
            public int getX() { return x; }
            public int getZ() { return z; }
        }
        record FakeClaim(FakeChunk chunk) {
            public FakeChunk getChunk() { return chunk; }
        }
        Object fakeTown = new Object() {
            public int getId() { return 12; }
            public String getName() { return "Aethelgard"; }
            public UUID getMayor() { return mayorId; }
            public Optional<String> getBio() { return Optional.of("Northern capital"); }
            public int getLevel() { return 4; }
            public BigDecimal getMoney() { return new BigDecimal("5000"); }
            public Map<UUID, Integer> getMembers() { return Map.of(mayorId, 1, UUID.randomUUID(), 2); }
            public String getColorRgb() { return "#FF5500"; }
            public Optional<Object> getSpawn() { return Optional.empty(); }
        };
        record FakeTownClaim(Object claim, Object town) {}
        Object fakeClaimWorld = new Object() {
            public List<Object> getClaims() {
                return List.of(
                        new FakeTownClaim(new FakeClaim(new FakeChunk(0, 0)), fakeTown),
                        new FakeTownClaim(new FakeClaim(new FakeChunk(0, 1)), fakeTown)
                );
            }
        };

        var entries = HuskTownsSourceBackend.captureWorldClaims(world, fakeClaimWorld, Map.of("world", world), null);
        assertEquals(1, entries.size());
        var raw = entries.getFirst();
        assertEquals("ht-12", raw.id());
        assertEquals("Aethelgard", raw.name());
        assertEquals("Northern capital", raw.bio());
        assertEquals(0xFF5500, raw.customColorRgb());
        assertEquals(2, raw.totalChunks());

        var snap = new HuskTownSnapshot(raw.id(), raw.name(), "Steve", raw.bio(),
                raw.level(), raw.memberCount(), raw.totalChunks(), raw.money(),
                raw.customColorRgb(), raw.chunksByWorld(), raw.spawnByWorld());
        var rendered = renderer.render(List.of(snap));
        var area = rendered.get(world).get(HuskTownsFrameRenderer.LAYER_ID).areas().get("ht-12");
        assertNotNull(area);
        assertEquals(0xFF5500, area.lineColor().rgb());
        assertEquals(1, area.footprints().size());
        assertTrue(area.detailHtml().contains("Northern capital"));
        assertSame(rendered, renderer.render(List.of(snap)));
    }
}
