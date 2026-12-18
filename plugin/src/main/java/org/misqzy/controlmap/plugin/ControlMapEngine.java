package org.misqzy.controlmap.plugin;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;

import lombok.Getter;
import lombok.experimental.Accessors;
import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.model.FrameMetadata;
import org.misqzy.controlmap.core.model.RenderFrame;
import org.misqzy.controlmap.core.model.RenderedLayer;
import org.misqzy.controlmap.core.model.WorldRef;
import org.misqzy.controlmap.core.module.CaptureSession;
import org.misqzy.controlmap.core.module.CapturedData;
import org.misqzy.controlmap.core.module.MapPlatformModule;
import org.misqzy.controlmap.core.module.SourceRenderResult;
import org.misqzy.controlmap.core.module.TerritorySourceModule;
import org.misqzy.controlmap.plugin.PluginScheduler.ScheduledTask;

/**
 * Coordinates time-sliced main-thread captures across all active {@link TerritorySourceModule}s,
 * builds a unified {@link RenderFrame} off-thread, and publishes it to all ready {@link MapPlatformModule}s.
 */
final class ControlMapEngine {
    private final Logger logger;
    private final PluginScheduler scheduler;
    private final List<TerritorySourceModule> sources;
    private final List<MapPlatformModule> maps;
    private final FrameMetadata metadata;
    private final int interval;
    private final int fullRescanInterval;
    private final int entriesPerTick;
    private final long captureBudgetNanos;

    private final Map<MapPlatformModule, MapReadinessState> previousMapStates = new IdentityHashMap<>();
    private final Map<TerritorySourceModule, SourceRenderResult> latestSourceResults = new IdentityHashMap<>();
    private final Queue<PendingCapture> captureQueue = new ArrayDeque<>();
    private final List<CompletedCapture> completedCaptures = new ArrayList<>();
    private final AtomicBoolean republishRequested = new AtomicBoolean();
    private final AtomicBoolean immediatePollRequested = new AtomicBoolean();
    private final AtomicBoolean fullRescanRequested = new AtomicBoolean();
    private final AtomicBoolean stopped = new AtomicBoolean();
    private final Object asyncWorkLock = new Object();

    private @Nullable ScheduledTask timer;
    private int ticksUntilScan;
    private int ticksUntilFull;
    private long captureNanos;
    private int captureTicks;
    private volatile boolean processing;
    private boolean pendingMapStateChange;
    private boolean forceNextPublish;
    private boolean hasMapFrameData;
    private @Nullable String captureError;
    private volatile @Nullable ScheduledTask pendingTask;
    private volatile @Nullable RenderFrame lastFrame;

    @Getter
    @Accessors(fluent = true)
    private volatile @Nullable Metrics lastUpdate;
    @Getter
    @Accessors(fluent = true)
    private volatile @Nullable String lastError;

    record EngineSettings(int interval, int fullRescanInterval, int entriesPerTick, int budgetMillis) {}

    ControlMapEngine(Logger logger, PluginScheduler scheduler, List<TerritorySourceModule> sources,
                     List<MapPlatformModule> maps, FrameMetadata metadata, EngineSettings settings) {
        this.logger = logger;
        this.scheduler = scheduler;
        this.sources = List.copyOf(sources);
        this.maps = List.copyOf(maps);
        this.metadata = metadata;
        this.interval = settings.interval();
        this.fullRescanInterval = settings.fullRescanInterval();
        this.entriesPerTick = settings.entriesPerTick();
        this.captureBudgetNanos = TimeUnit.MILLISECONDS.toNanos(settings.budgetMillis());
    }

    void start() {
        stopped.set(false);
        timer = scheduler.runGlobalTimer(this::tick, 1, 1);
    }

    void stop() {
        stopped.set(true);
        ScheduledTask activeTimer = timer;
        if (activeTimer != null) {
            activeTimer.cancel();
            timer = null;
        }
        processing = false;
        ScheduledTask activePending = pendingTask;
        if (activePending != null) {
            activePending.cancel();
            pendingTask = null;
        }
        // Wait for any already-running async batch/publish to exit before modules are disabled.
        synchronized (asyncWorkLock) {
            captureQueue.clear();
            completedCaptures.clear();
            captureError = null;
        }
    }

    void requestFullRescan() {
        sources.forEach(TerritorySourceModule::requestFullRescan);
        fullRescanRequested.set(true);
    }

    void requestRepublish() {
        republishRequested.set(true);
    }

    void requestImmediatePoll() {
        immediatePollRequested.set(true);
    }

    private void tick() {
        if (stopped.get()) {
            return;
        }
        if (ticksUntilScan > 0) {
            ticksUntilScan--;
        }
        if (ticksUntilFull > 0) {
            ticksUntilFull--;
        }
        if (processing) {
            return;
        }

        try {
            long captureStarted = System.nanoTime();
            boolean anyMapReady = false;
            for (MapPlatformModule map : maps) {
                boolean ready;
                long gen;
                try {
                    ready = map.isReady();
                    gen = map.readinessGeneration();
                } catch (RuntimeException | LinkageError exception) {
                    lastError = map.displayName() + ": " + describeError(exception);
                    logger.log(Level.WARNING, "Could not inspect readiness of " + map.displayName(), exception);
                    continue;
                }
                if (ready) {
                    anyMapReady = true;
                }
                MapReadinessState current = new MapReadinessState(ready, gen);
                MapReadinessState prev = previousMapStates.put(map, current);
                if (prev == null || !prev.equals(current)) {
                    if (ready) {
                        pendingMapStateChange = true;
                    }
                }
            }

            if (captureQueue.isEmpty() && completedCaptures.isEmpty()) {
                boolean requestedFull = fullRescanRequested.getAndSet(false);
                boolean mapStateChanged = pendingMapStateChange;
                boolean forceRepublish = republishRequested.getAndSet(false) || mapStateChanged;
                boolean immediatePoll = immediatePollRequested.getAndSet(false);
                boolean needsInitialMapCapture = anyMapReady && !hasMapFrameData;

                if (requestedFull || ticksUntilScan == 0 || ticksUntilFull == 0
                        || forceRepublish || immediatePoll || needsInitialMapCapture) {
                    pendingMapStateChange = false;
                    ticksUntilScan = interval;
                    boolean fullDue = requestedFull || ticksUntilFull == 0 || needsInitialMapCapture;
                    if (fullDue) {
                        ticksUntilFull = fullRescanInterval;
                    }
                    String sourceError = null;
                    for (TerritorySourceModule source : sources) {
                        try {
                            source.beforeCapturePoll();
                            boolean includeMap = anyMapReady && source.hasRenderableLayers();
                            boolean sourceFull = fullDue
                                    || source.requiresFullRescan()
                                    || (forceRepublish && (!hasMapFrameData || lastFrame == null));
                            CaptureSession session = source.beginCapture(includeMap, sourceFull);
                            if (session != null) {
                                captureQueue.add(new PendingCapture(source, session, includeMap, -1));
                            }
                        } catch (RuntimeException | LinkageError exception) {
                            sourceError = source.displayName() + ": " + describeError(exception);
                            source.requestFullRescan();
                            logger.log(Level.WARNING, "Could not begin capture for " + source.displayName(), exception);
                        }
                    }
                    if (sourceError != null) {
                        if (captureQueue.isEmpty()) {
                            lastError = sourceError;
                        } else {
                            captureError = sourceError;
                        }
                    } else {
                        captureError = null;
                    }
                    if (!captureQueue.isEmpty()) {
                        captureNanos = 0;
                        captureTicks = 0;
                        if (forceRepublish) {
                            forceNextPublish = true;
                        }
                    } else if (forceRepublish && anyMapReady && hasMapFrameData && lastFrame != null) {
                        RenderFrame cached = lastFrame;
                        processing = true;
                        pendingTask = scheduler.runAsync(() -> {
                            String publishError = null;
                            Throwable failure = null;
                            synchronized (asyncWorkLock) {
                                if (stopped.get()) {
                                    return;
                                }
                                try {
                                    publishError = publishOnly(cached);
                                } catch (Throwable caught) {
                                    failure = caught;
                                }
                            }
                            if (!stopped.get()) {
                                String finalError = publishError;
                                Throwable finalFailure = failure;
                                runGlobalSafely(() -> finishProcess(null, finalFailure, finalError, false));
                            }
                        });
                        return;
                    }
                }
            }

            if (!captureQueue.isEmpty()) {
                captureTicks++;
                long deadline = captureStarted + captureBudgetNanos;
                int remaining = entriesPerTick;
                while (!captureQueue.isEmpty() && remaining > 0) {
                    PendingCapture current = captureQueue.peek();
                    if (current.startedTick() < 0) {
                        current = new PendingCapture(current.source(), current.session(), current.includeMap(), captureTicks);
                        captureQueue.poll();
                        ((ArrayDeque<PendingCapture>) captureQueue).addFirst(current);
                    }
                    try {
                        boolean done = current.session().advance(remaining, deadline);
                        if (done) {
                            captureQueue.poll();
                            CapturedData finished = current.session().finish();
                            completedCaptures.add(new CompletedCapture(
                                    current.source(), finished, current.includeMap()));
                            int cost = current.startedTick() == captureTicks
                                    ? Math.max(1, finished.scannedEntities())
                                    : 1;
                            remaining -= cost;
                        } else {
                            break;
                        }
                    } catch (RuntimeException | LinkageError exception) {
                        captureQueue.poll();
                        String err = current.source().displayName() + ": " + describeError(exception);
                        lastError = err;
                        captureError = err;
                        current.source().requestFullRescan();
                        logger.log(Level.WARNING, "Could not capture data from " + current.source().displayName(), exception);
                    }
                    if (System.nanoTime() - deadline >= 0) {
                        break;
                    }
                }
                captureNanos += System.nanoTime() - captureStarted;

                if (captureQueue.isEmpty() && !completedCaptures.isEmpty()) {
                    List<CompletedCapture> batch = List.copyOf(completedCaptures);
                    completedCaptures.clear();
                    long elapsed = captureNanos;
                    int ticks = captureTicks;
                    boolean publishMaps = anyMapReady;
                    boolean forcePublish = forceNextPublish;
                    forceNextPublish = false;
                    String priorCaptureError = captureError;
                    captureError = null;
                    processing = true;
                    pendingTask = scheduler.runAsync(() -> {
                        BatchOutcome outcome = null;
                        Throwable failure = null;
                        synchronized (asyncWorkLock) {
                            if (stopped.get()) {
                                return;
                            }
                            try {
                                outcome = processBatch(batch, elapsed, ticks, publishMaps, forcePublish);
                            } catch (Throwable caught) {
                                failure = caught;
                            }
                        }
                        if (!stopped.get()) {
                            BatchOutcome finalOutcome = outcome;
                            Throwable finalFailure = failure;
                            String combinedError = finalOutcome != null && finalOutcome.error() != null
                                    ? finalOutcome.error() : priorCaptureError;
                            boolean markHasMapFrame = finalOutcome != null && finalOutcome.anyMapSourceSucceeded();
                            runGlobalSafely(() -> finishProcess(
                                    finalOutcome == null ? null : finalOutcome.metrics(),
                                    finalFailure, combinedError, markHasMapFrame));
                        }
                    });
                }
            }
        } catch (RuntimeException | LinkageError exception) {
            processing = false;
            pendingTask = null;
            captureQueue.clear();
            completedCaptures.clear();
            lastError = describeError(exception);
            sources.forEach(TerritorySourceModule::requestFullRescan);
            logger.log(Level.WARNING, "Could not capture territory data", exception);
        }
    }

    private void runGlobalSafely(Runnable task) {
        if (stopped.get()) {
            return;
        }
        try {
            scheduler.runGlobal(() -> {
                if (!stopped.get()) {
                    task.run();
                }
            });
        } catch (RuntimeException ignored) {
            // Plugin may be disabling concurrently.
        }
    }

    private void finishProcess(@Nullable Metrics metrics, @Nullable Throwable failure,
                               @Nullable String nonFatalError, boolean markHasMapFrame) {
        if (!processing || stopped.get()) {
            return;
        }
        processing = false;
        pendingTask = null;
        if (failure != null) {
            lastError = describeError(failure);
            sources.forEach(TerritorySourceModule::requestFullRescan);
            logger.log(Level.WARNING, "Could not update map markers", failure);
            return;
        }
        lastError = nonFatalError;
        if (markHasMapFrame) {
            hasMapFrameData = true;
        }
        if (metrics != null) {
            lastUpdate = metrics;
            if (metrics.full()) {
                ticksUntilFull = fullRescanInterval;
            }
        }
    }

    private BatchOutcome processBatch(List<CompletedCapture> batch, long captureElapsed, int ticks,
                                      boolean publishMaps, boolean forcePublish) {
        long start = System.nanoTime();
        boolean anyFull = false;
        int scannedEntities = 0;
        String error = null;
        boolean anyChanged = forcePublish || lastFrame == null;
        boolean anyMapSourceSucceeded = false;
        for (CompletedCapture item : batch) {
            if (stopped.get()) {
                return new BatchOutcome(new Metrics(anyFull, scannedEntities, 0, 0, ticks,
                        captureElapsed, 0, 0, System.nanoTime()), error, anyMapSourceSucceeded);
            }
            anyFull |= item.captured().full();
            scannedEntities += item.captured().scannedEntities();
            try {
                SourceRenderResult result = item.source().processCapture(item.captured());
                if (item.includeMap()) {
                    anyMapSourceSucceeded = true;
                    SourceRenderResult prev = latestSourceResults.put(item.source(), result);
                    if (!result.equals(prev)) {
                        anyChanged = true;
                    }
                } else {
                    SourceRenderResult prev = latestSourceResults.get(item.source());
                    if (prev == null) {
                        latestSourceResults.put(item.source(), result);
                    } else {
                        latestSourceResults.put(item.source(),
                                new SourceRenderResult(prev.worlds(), result.totalEntities(), result.totalClaims()));
                    }
                }
            } catch (RuntimeException | LinkageError exception) {
                error = item.source().displayName() + ": " + describeError(exception);
                item.source().requestFullRescan();
                logger.log(Level.WARNING, "Could not process capture for " + item.source().displayName(), exception);
            }
        }

        int totalEntities = 0;
        long totalClaims = 0;
        for (TerritorySourceModule source : sources) {
            SourceRenderResult result = latestSourceResults.get(source);
            if (result != null) {
                totalEntities += result.totalEntities();
                totalClaims += result.totalClaims();
            }
        }

        RenderFrame frame = lastFrame;
        boolean shouldPublish = false;
        if (anyChanged || frame == null) {
            Map<WorldRef, Map<String, RenderedLayer>> mergedWorlds = new HashMap<>();
            for (TerritorySourceModule source : sources) {
                SourceRenderResult result = latestSourceResults.get(source);
                if (result == null) {
                    continue;
                }
                result.worlds().forEach((world, layers) ->
                        mergedWorlds.computeIfAbsent(world, ignored -> new LinkedHashMap<>()).putAll(layers));
            }
            Map<WorldRef, Map<String, RenderedLayer>> immutableWorlds = new HashMap<>();
            mergedWorlds.forEach((world, layers) -> immutableWorlds.put(world, Map.copyOf(layers)));
            RenderFrame nextFrame = new RenderFrame(metadata, immutableWorlds);
            shouldPublish = publishMaps && (forcePublish || !nextFrame.equals(lastFrame));
            if (publishMaps || batch.stream().anyMatch(CompletedCapture::includeMap)) {
                lastFrame = nextFrame;
            }
            frame = nextFrame;
        }

        long processedAt = System.nanoTime();
        if (shouldPublish && frame != null) {
            String publishError = publishToMaps(frame);
            if (publishError != null) {
                error = publishError;
            }
        }
        long publishedAt = System.nanoTime();
        Metrics metrics = new Metrics(anyFull, scannedEntities, totalEntities, totalClaims, ticks,
                captureElapsed, processedAt - start, publishedAt - processedAt, publishedAt);
        return new BatchOutcome(metrics, error, anyMapSourceSucceeded);
    }

    private @Nullable String publishOnly(RenderFrame frame) {
        return publishToMaps(frame);
    }

    private @Nullable String publishToMaps(RenderFrame frame) {
        String publishError = null;
        for (MapPlatformModule map : maps) {
            if (stopped.get()) {
                break;
            }
            try {
                if (!map.isReady()) {
                    continue;
                }
                map.publish(frame);
            } catch (RuntimeException | LinkageError exception) {
                publishError = map.displayName() + ": " + describeError(exception);
                logger.log(Level.WARNING, "Could not publish markers to " + map.displayName(), exception);
            }
        }
        return publishError;
    }

    private static String describeError(Throwable failure) {
        String message = failure.getMessage();
        return message == null || message.isBlank()
                ? failure.getClass().getSimpleName()
                : failure.getClass().getSimpleName() + ": " + message;
    }

    private record MapReadinessState(boolean ready, long generation) {}

    private record PendingCapture(TerritorySourceModule source, CaptureSession session,
                                  boolean includeMap, int startedTick) {}

    private record CompletedCapture(TerritorySourceModule source, CapturedData captured, boolean includeMap) {}

    private record BatchOutcome(Metrics metrics, @Nullable String error, boolean anyMapSourceSucceeded) {}

    record Metrics(boolean full, int scannedEntities, int totalEntities, long totalClaims,
                   int captureTicks, long captureNanos, long processNanos, long publishNanos, long completedAt) {}
}
