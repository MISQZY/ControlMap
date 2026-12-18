package org.misqzy.controlmap.plugin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.misqzy.controlmap.core.model.FrameMetadata;
import org.misqzy.controlmap.core.model.IconSpec;
import org.misqzy.controlmap.core.model.LayerDescriptor;
import org.misqzy.controlmap.core.model.PointMarkerData;
import org.misqzy.controlmap.core.model.RenderFrame;
import org.misqzy.controlmap.core.model.RenderedLayer;
import org.misqzy.controlmap.core.model.WorldRef;
import org.misqzy.controlmap.core.module.CaptureSession;
import org.misqzy.controlmap.core.module.CapturedData;
import org.misqzy.controlmap.core.module.MapPlatformContext;
import org.misqzy.controlmap.core.module.MapPlatformModule;
import org.misqzy.controlmap.core.module.ModuleEnvironment;
import org.misqzy.controlmap.core.module.SourceContext;
import org.misqzy.controlmap.core.module.SourceRenderResult;
import org.misqzy.controlmap.core.module.TerritorySourceModule;

class ControlMapEngineTest {
    @Test
    void mergesMultipleSourcesIsolatesMapFailuresAndRepublishesOnGenerationBump() {
        var world = new WorldRef(UUID.randomUUID(), "world");
        var townyLayer = new LayerDescriptor("towny.towns", "towny", "basic", "Towns", false, 10, 10, Map.of());
        var poiLayer = new LayerDescriptor("poi.statue", "poi", "poi", "Statues", false, 50, 100, Map.of());
        var icon = new IconSpec("poi-statue-default", "control-map/poi/statue.png", 16, 32);

        var townySource = new StubSource("towny", townyLayer, world, "town-1", icon);
        var poiSource = new StubSource("poi", poiLayer, world, "statue-1", icon);

        var brokenMap = new StubMap("broken", true);
        var healthyMap = new StubMap("healthy", false);

        var tickRef = new AtomicReference<Runnable>();
        var scheduler = new PluginScheduler() {
            @Override public ScheduledTask runGlobal(Runnable task) { task.run(); return () -> {}; }
            @Override public ScheduledTask runGlobalTimer(Runnable task, long delay, long period) { tickRef.set(task); return () -> {}; }
            @Override public ScheduledTask runAsync(Runnable task) { task.run(); return () -> {}; }
        };

        var metadata = new FrameMetadata(List.of(townyLayer, poiLayer), Map.of(icon.key(), icon),
                Map.of(), Map.of(), true);
        var engine = new ControlMapEngine(
                Logger.getLogger("ControlMapEngineTest"),
                scheduler,
                List.of(townySource, poiSource),
                List.of(brokenMap, healthyMap),
                metadata,
                new ControlMapEngine.EngineSettings(100, 1200, 512, 2)
        );
        engine.start();

        // Tick 1: both sources capture, merge into one frame, brokenMap throws, healthyMap still receives both layers.
        tickRef.get().run();
        assertEquals(1, healthyMap.published.size());
        RenderFrame firstFrame = healthyMap.published.getFirst();
        assertTrue(firstFrame.worlds().get(world).containsKey("towny.towns"));
        assertTrue(firstFrame.worlds().get(world).containsKey("poi.statue"));
        assertNotNull(engine.lastUpdate());
        assertEquals(2, engine.lastUpdate().totalEntities());
        assertNotNull(engine.lastError());
        assertTrue(engine.lastError().contains("broken"));

        // Map plugin restarts (readinessGeneration bumps) while sources have no changes -> cached frame republished.
        int capturesBefore = townySource.captures.get() + poiSource.captures.get();
        healthyMap.generation.incrementAndGet();
        tickRef.get().run();
        assertEquals(2, healthyMap.published.size());
        assertEquals(capturesBefore, townySource.captures.get() + poiSource.captures.get());

        // Unchanged capture skips redundant map.publish() calls.
        poiSource.dirty = true;
        engine.requestImmediatePoll();
        tickRef.get().run();
        assertEquals(2, healthyMap.published.size());
        assertEquals(2, poiSource.captures.get());

        // Immediate poll requested by POI mutation with changed data runs and publishes right away.
        poiSource.labelVersion++;
        poiSource.dirty = true;
        engine.requestImmediatePoll();
        tickRef.get().run();
        assertEquals(3, healthyMap.published.size());
        assertEquals(3, poiSource.captures.get());

        engine.stop();
    }

    @Test
    void recoversFromRunAsyncFailureWithoutDeadlockAndIsolatesIsReadyThrow() {
        var world = new WorldRef(UUID.randomUUID(), "world");
        var layer = new LayerDescriptor("poi.statue", "poi", "poi", "Statues", false, 50, 100, Map.of());
        var icon = new IconSpec("poi-statue-default", "control-map/poi/statue.png", 16, 32);
        var source = new StubSource("poi", layer, world, "statue-1", icon);
        var healthyMap = new StubMap("healthy", false);

        var throwOnReady = new AtomicInteger();
        MapPlatformModule flakyReadyMap = new MapPlatformModule() {
            @Override public String id() { return "flaky"; }
            @Override public String displayName() { return "FlakyMap"; }
            @Override public boolean isAvailable(ModuleEnvironment env) { return true; }
            @Override public void enable(MapPlatformContext ctx, FrameMetadata meta) {}
            @Override public void updateMetadata(FrameMetadata meta) {}
            @Override public void disable() {}
            @Override public long readinessGeneration() { return 0; }
            @Override public boolean isReady() {
                if (throwOnReady.incrementAndGet() >= 2) {
                    throw new IllegalStateException("isReady boom");
                }
                return true;
            }
            @Override public void publish(RenderFrame frame) {}
        };

        var failFirstAsync = new AtomicInteger(1);
        var tickRef = new AtomicReference<Runnable>();
        var scheduler = new PluginScheduler() {
            @Override public ScheduledTask runGlobal(Runnable task) { task.run(); return () -> {}; }
            @Override public ScheduledTask runGlobalTimer(Runnable task, long delay, long period) { tickRef.set(task); return () -> {}; }
            @Override public ScheduledTask runAsync(Runnable task) {
                if (failFirstAsync.getAndDecrement() > 0) {
                    throw new IllegalStateException("transient scheduler failure");
                }
                task.run();
                return () -> {};
            }
        };

        var metadata = new FrameMetadata(List.of(layer), Map.of(icon.key(), icon), Map.of(), Map.of(), false);
        var engine = new ControlMapEngine(
                Logger.getLogger("ControlMapEngineTest"),
                scheduler,
                List.of(source),
                List.of(flakyReadyMap, healthyMap),
                metadata,
                new ControlMapEngine.EngineSettings(1, 1200, 512, 2)
        );
        engine.start();

        // Tick 1: scheduler.runAsync throws -> engine must NOT deadlock on processing=true.
        tickRef.get().run();
        assertTrue(healthyMap.published.isEmpty());
        assertNotNull(engine.lastError());

        // Tick 2: engine recovers, flakyReadyMap.isReady() throws during publish, healthyMap still publishes!
        tickRef.get().run();
        assertEquals(1, healthyMap.published.size());
        engine.stop();
    }

    @Test
    void recapturesMapDataWhenMapBecomesReadyAfterBackgroundOnlyCaptureAndPreservesMidCaptureSignals() {
        var world = new WorldRef(UUID.randomUUID(), "world");
        var layer = new LayerDescriptor("towny.towns", "towny", "basic", "Towns", false, 10, 10, Map.of());
        var icon = new IconSpec("town-spawn", "control-map/town-spawn.png", 16, 29);

        var source = new StubSource("towny", layer, world, "town-1", icon);
        source.background = true;
        source.stepsPerCapture = 2;
        var map = new StubMap("bluemap", false);
        map.ready = false;

        var tickRef = new AtomicReference<Runnable>();
        var scheduler = new PluginScheduler() {
            @Override public ScheduledTask runGlobal(Runnable task) { task.run(); return () -> {}; }
            @Override public ScheduledTask runGlobalTimer(Runnable task, long delay, long period) { tickRef.set(task); return () -> {}; }
            @Override public ScheduledTask runAsync(Runnable task) { task.run(); return () -> {}; }
        };
        var metadata = new FrameMetadata(List.of(layer), Map.of(icon.key(), icon), Map.of(), Map.of(), true);
        var engine = new ControlMapEngine(
                Logger.getLogger("ControlMapEngineTest"),
                scheduler,
                List.of(source),
                List.of(map),
                metadata,
                new ControlMapEngine.EngineSettings(100, 1200, 512, 2)
        );
        engine.start();

        // Background-only capture while map is not ready (takes 2 ticks).
        tickRef.get().run();
        tickRef.get().run();
        assertEquals(0, map.published.size());

        // Map becomes ready -> engine must run a real map capture instead of publishing an empty cached frame.
        map.ready = true;
        tickRef.get().run();
        // Signal mid-capture while session is on step 1 of 2.
        source.labelVersion++;
        source.dirty = true;
        engine.requestImmediatePoll();
        tickRef.get().run();
        assertEquals(1, map.published.size());
        assertTrue(map.published.getFirst().worlds().containsKey(world));

        // Mid-capture immediatePoll signal was preserved and executes on the next tick.
        source.labelVersion++;
        tickRef.get().run();
        tickRef.get().run();
        assertEquals(2, map.published.size());

        engine.stop();
    }

    private static final class StubSource implements TerritorySourceModule {
        private final String id;
        private final LayerDescriptor descriptor;
        private final WorldRef world;
        private final String pointId;
        private final IconSpec icon;
        private final AtomicInteger captures = new AtomicInteger();
        private boolean dirty = true;
        private boolean background;
        private int stepsPerCapture = 1;
        private int labelVersion = 1;

        private StubSource(String id, LayerDescriptor descriptor, WorldRef world, String pointId, IconSpec icon) {
            this.id = id;
            this.descriptor = descriptor;
            this.world = world;
            this.pointId = pointId;
            this.icon = icon;
        }

        @Override public String id() { return id; }
        @Override public String displayName() { return id; }
        @Override public boolean isAvailable(ModuleEnvironment env) { return true; }
        @Override public void enable(SourceContext context) {}
        @Override public void disable() {}
        @Override public boolean isActive() { return true; }
        @Override public boolean hasRenderableLayers() { return true; }
        @Override public boolean hasBackgroundFeatures() { return background; }
        @Override public List<LayerDescriptor> declaredLayers() { return List.of(descriptor); }
        @Override public Map<String, IconSpec> declaredIcons() { return Map.of(icon.key(), icon); }
        @Override public void requestFullRescan() { dirty = true; }

        @Override
        public @Nullable CaptureSession beginCapture(boolean includeMapData, boolean fullDue) {
            if (!dirty && !fullDue) {
                return null;
            }
            dirty = false;
            captures.incrementAndGet();
            int neededSteps = stepsPerCapture;
            return new CaptureSession() {
                private int steps;
                @Override public boolean advance(int maxEntries, long deadlineNanos) { return ++steps >= neededSteps; }
                @Override public CapturedData finish() {
                    return new CapturedData() {
                        @Override public boolean full() { return fullDue; }
                        @Override public int scannedEntities() { return 1; }
                    };
                }
            };
        }

        @Override
        public SourceRenderResult processCapture(CapturedData captured) {
            String label = pointId + "-v" + labelVersion;
            var point = new PointMarkerData(pointId, 10, 64, 10, icon, label, label, label);
            var layer = new RenderedLayer(descriptor, Map.of(), Map.of(pointId, point));
            return new SourceRenderResult(Map.of(world, Map.of(descriptor.id(), layer)), 1, 1);
        }
    }

    private static final class StubMap implements MapPlatformModule {
        private final String id;
        private final boolean failOnPublish;
        private final AtomicLong generation = new AtomicLong(1);
        private final List<RenderFrame> published = new ArrayList<>();
        private boolean ready = true;

        private StubMap(String id, boolean failOnPublish) {
            this.id = id;
            this.failOnPublish = failOnPublish;
        }

        @Override public String id() { return id; }
        @Override public String displayName() { return id; }
        @Override public boolean isAvailable(ModuleEnvironment env) { return true; }
        @Override public void enable(MapPlatformContext context, FrameMetadata metadata) {}
        @Override public void updateMetadata(FrameMetadata metadata) {}
        @Override public boolean isReady() { return ready; }
        @Override public long readinessGeneration() { return generation.get(); }
        @Override public void disable() {}

        @Override
        public void publish(RenderFrame frame) {
            if (failOnPublish) {
                throw new IllegalStateException("Simulated map failure");
            }
            published.add(frame);
        }
    }
}
