package org.misqzy.controlmap.core.util;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.jspecify.annotations.Nullable;

/**
 * Coalescing single-threaded background writer for persistent module YAML files.
 * Keeps disk I/O off the server main thread while guaranteeing strict write ordering
 * and a clean flush on shutdown.
 */
public final class AsyncFileWriter {
    private final String name;
    private final @Nullable Logger logger;
    private final ExecutorService executor;
    private final AtomicReference<@Nullable Runnable> pendingTask = new AtomicReference<>();
    private final AtomicBoolean scheduled = new AtomicBoolean();
    private final Object lifecycleLock = new Object();
    private final Object writeLock = new Object();
    private volatile boolean closed;

    public AsyncFileWriter(String name, @Nullable Logger logger) {
        this.name = name;
        this.logger = logger;
        this.executor = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "ControlMap-IO-" + name);
            thread.setDaemon(true);
            return thread;
        });
    }

    /**
     * Queues a write task. If multiple writes are queued before the writer wakes up,
     * intermediate writes are coalesced and only the latest snapshot is written.
     */
    public void submitLatest(Runnable writeTask) {
        synchronized (lifecycleLock) {
            if (closed) {
                runSafely(writeTask);
                return;
            }
            pendingTask.set(writeTask);
            if (scheduled.compareAndSet(false, true)) {
                try {
                    executor.execute(this::drain);
                } catch (RuntimeException rejected) {
                    scheduled.set(false);
                    Runnable latest = pendingTask.getAndSet(null);
                    if (latest != null) {
                        runSafely(latest);
                    }
                }
            }
        }
    }

    private void drain() {
        try {
            while (true) {
                Runnable task = pendingTask.getAndSet(null);
                if (task != null) {
                    runSafely(task);
                }
                scheduled.set(false);
                if (pendingTask.get() == null || !scheduled.compareAndSet(false, true)) {
                    break;
                }
            }
        } finally {
            scheduled.set(false);
        }
    }

    /**
     * Stops the background worker, waits for any in-flight write to finish, and flushes the latest queued task once.
     */
    public void flushAndClose() {
        synchronized (lifecycleLock) {
            if (closed) {
                return;
            }
            closed = true;
            executor.shutdown();
        }
        try {
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                executor.shutdownNow();
                executor.awaitTermination(2, TimeUnit.SECONDS);
            }
        } catch (InterruptedException interrupted) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
        Runnable remaining = pendingTask.getAndSet(null);
        if (remaining != null) {
            runSafely(remaining);
        }
    }

    private void runSafely(Runnable task) {
        synchronized (writeLock) {
            try {
                task.run();
            } catch (Throwable failure) {
                if (logger != null) {
                    logger.log(Level.WARNING, "Background file write failed for " + name, failure);
                }
            }
        }
    }
}
