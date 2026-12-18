package org.misqzy.controlmap.core.module;

/**
 * Time-sliced main-thread capture cursor for a {@link TerritorySourceModule}.
 */
public interface CaptureSession {
    /**
     * Advances capture up to {@code maxEntries} or until {@code deadlineNanos} is exceeded.
     *
     * @return {@code true} when the capture is complete and {@link #finish()} can be called.
     */
    boolean advance(int maxEntries, long deadlineNanos);

    /**
     * Produces an immutable snapshot handoff to be processed off the main thread.
     */
    CapturedData finish();
}
