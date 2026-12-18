package org.misqzy.controlmap.core.util;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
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
    private record TicketedTask(long ticket, Runnable task) {}

    private final String name;
    private final @Nullable Logger logger;
    private final ExecutorService executor;
    private final AtomicReference<@Nullable TicketedTask> pendingTask = new AtomicReference<>();
    private final AtomicBoolean scheduled = new AtomicBoolean();
    private final AtomicLong ticketCounter = new AtomicLong();
    private final Object lifecycleLock = new Object();
    private final Object writeLock = new Object();
    private long lastExecutedTicket;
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
        TicketedTask syncFallback = null;
        synchronized (lifecycleLock) {
            TicketedTask next = new TicketedTask(ticketCounter.incrementAndGet(), writeTask);
            if (closed) {
                pendingTask.set(null);
                syncFallback = next;
            } else {
                pendingTask.set(next);
                if (scheduled.compareAndSet(false, true)) {
                    try {
                        executor.execute(this::drain);
                    } catch (RuntimeException rejected) {
                        scheduled.set(false);
                        syncFallback = pendingTask.getAndSet(null);
                    }
                }
            }
        }
        if (syncFallback != null) {
            runSafely(syncFallback);
        }
    }

    private void drain() {
        boolean ownsSchedule = true;
        try {
            while (true) {
                TicketedTask item = pendingTask.getAndSet(null);
                if (item != null) {
                    runSafely(item);
                }
                ownsSchedule = false;
                scheduled.set(false);
                if (pendingTask.get() == null || !scheduled.compareAndSet(false, true)) {
                    break;
                }
                ownsSchedule = true;
            }
        } finally {
            if (ownsSchedule) {
                scheduled.set(false);
            }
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
        TicketedTask remaining = pendingTask.getAndSet(null);
        if (remaining != null) {
            runSafely(remaining);
        }
    }

    private void runSafely(TicketedTask item) {
        synchronized (writeLock) {
            if (item.ticket() <= lastExecutedTicket) {
                return;
            }
            lastExecutedTicket = item.ticket();
            try {
                item.task().run();
            } catch (Throwable failure) {
                if (logger != null) {
                    logger.log(Level.WARNING, "Background file write failed for " + name, failure);
                }
            }
        }
    }
}
