package org.misqzy.controlmap.source.plotsquared;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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

class PlotSquaredModuleTest {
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
    void capturesBasePlotsSkipsNonBaseMergedAndRendersRegions() throws Exception {
        var settings = PlotSquaredSettings.load(tempDir, STUB_LOC, Set.of());
        var renderer = new PlotSquaredFrameRenderer(settings);
        var world = new WorldRef(UUID.randomUUID(), "plots");
        UUID ownerId = UUID.randomUUID();
        UUID trustedId = UUID.randomUUID();

        record FakeVec(int x, int z) {
            public int getX() { return x; }
            public int getZ() { return z; }
        }
        record FakeRegion(FakeVec min, FakeVec max) {
            public FakeVec getMinimumPoint() { return min; }
            public FakeVec getMaximumPoint() { return max; }
        }
        Object fakeArea = new Object() {
            public String getWorldName() { return "plots"; }
        };
        Object nonBasePlot = new Object() {
            public boolean isBasePlot() { return false; }
        };
        assertNull(PlotSquaredSourceBackend.captureRawPlot(nonBasePlot, Map.of("plots", world), null));

        Object basePlot = new Object() {
            public boolean isBasePlot() { return true; }
            public Object getArea() { return fakeArea; }
            public Set<FakeRegion> getRegions() {
                return Set.of(new FakeRegion(new FakeVec(0, 0), new FakeVec(31, 31)));
            }
            public Object getId() { return "1;2"; }
            public String getAlias() { return "§bGrand Plaza"; }
            public UUID getOwnerAbs() { return ownerId; }
            public Set<UUID> getTrusted() { return Set.of(ownerId, trustedId); }
            public Set<UUID> getMembers() { return Set.of(); }
        };

        var raw = PlotSquaredSourceBackend.captureRawPlot(basePlot, Map.of("plots", world), null);
        assertNotNull(raw);
        assertEquals("ps-plots-1_2", raw.id());
        assertEquals("1;2", raw.plotId());
        assertEquals("Grand Plaza", raw.alias());
        assertEquals(List.of(trustedId), raw.trustedUuids());
        assertEquals(1, raw.footprints().size());

        var snap = new PlotSquaredSnapshot(raw.id(), raw.plotId(), raw.world(), raw.alias(), "Alice",
                List.of("Bob"), raw.footprints());
        var rendered = renderer.render(List.of(snap));
        var area = rendered.get(world).get(PlotSquaredFrameRenderer.LAYER_ID).areas().get("ps-plots-1_2");
        assertNotNull(area);
        assertEquals("Grand Plaza", area.label());
        assertTrue(area.detailHtml().contains("Alice"));
        assertTrue(area.detailHtml().contains("Bob"));
        assertSame(rendered, renderer.render(List.of(snap)));

        assertTrue(PlotSquaredSourceBackend.isPlotMutationCommand("/p claim"));
        assertTrue(PlotSquaredSourceBackend.isPlotMutationCommand("/plot merge all"));
        assertFalse(PlotSquaredSourceBackend.isPlotMutationCommand("/p"));
        assertFalse(PlotSquaredSourceBackend.isPlotMutationCommand("/p home"));
    }
}
