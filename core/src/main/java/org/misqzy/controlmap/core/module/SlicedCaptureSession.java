package org.misqzy.controlmap.core.module;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.function.Function;

import org.jspecify.annotations.Nullable;

/**
 * Reusable time-sliced {@link CaptureSession} that maps raw source objects into immutable snapshots
 * across multiple server ticks while respecting both {@code maxEntries} and {@code deadlineNanos}.
 */
public final class SlicedCaptureSession<R, S> implements CaptureSession {
    private final Iterator<R> iterator;
    private final Function<R, @Nullable S> mapper;
    private final boolean full;
    private final List<S> collected = new ArrayList<>();

    public SlicedCaptureSession(Iterable<R> rawItems, Function<R, @Nullable S> mapper, boolean full) {
        this.iterator = rawItems.iterator();
        this.mapper = mapper;
        this.full = full;
    }

    @Override
    public boolean advance(int maxEntries, long deadlineNanos) {
        int limit = Math.max(1, maxEntries);
        int processed = 0;
        while (iterator.hasNext() && processed < limit) {
            R raw = iterator.next();
            if (raw != null) {
                S mapped = mapper.apply(raw);
                if (mapped != null) {
                    collected.add(mapped);
                }
            }
            processed++;
            if (processed >= 16 && (processed & 15) == 0 && System.nanoTime() - deadlineNanos >= 0) {
                return !iterator.hasNext();
            }
        }
        return !iterator.hasNext();
    }

    @Override
    public CapturedData finish() {
        return new ListCapturedData<>(List.copyOf(collected), full);
    }

    public record ListCapturedData<S>(List<S> items, boolean full) implements CapturedData {
        @Override
        public int scannedEntities() {
            return items.size();
        }
    }
}
