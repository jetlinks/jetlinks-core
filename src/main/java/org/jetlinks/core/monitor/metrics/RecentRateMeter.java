package org.jetlinks.core.monitor.metrics;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.function.LongSupplier;

/**
 * Event-driven rates over the last ten completed 100ms buckets.
 * Fixed memory per owner; reads neither establish a baseline nor start a timer.
 * A full first second is required before zero can mean an observed idle window.
 * @since 1.3.3
 */
public final class RecentRateMeter {
    private static final long BUCKET_NANOS = 100_000_000L;
    private static final int WINDOW_BUCKETS = 10;
    private static final int RING_SIZE = WINDOW_BUCKETS + 1;
    private final AtomicReferenceArray<Bucket> ring = new AtomicReferenceArray<>(RING_SIZE);
    private final int dimensions;
    private final LongSupplier nanoClock, epochClock;
    private final long startedNanos;

    public RecentRateMeter(int dimensions) {
        this(dimensions, System::nanoTime, System::currentTimeMillis);
    }

    public RecentRateMeter(int dimensions, LongSupplier nanoClock, LongSupplier epochClock) {
        if (dimensions < 1) throw new IllegalArgumentException("dimensions must be positive");
        this.dimensions = dimensions;
        this.nanoClock = nanoClock;
        this.epochClock = epochClock;
        this.startedNanos = nanoClock.getAsLong();
    }

    public void mark(int dimension, long amount) {
        mark(dimension, amount, nanoClock.getAsLong());
    }

    /** The supplied time must use this owner's monotonic clock. */
    public void mark(int dimension, long amount, long nowNanos) {
        if (dimension < 0 || dimension >= dimensions || amount < 0) throw new IllegalArgumentException("invalid rate increment");
        if (amount == 0) return;
        long elapsed = nowNanos - startedNanos;
        if (elapsed < 0) return;
        long sequence = elapsed / BUCKET_NANOS;
        int index = (int) (sequence % RING_SIZE);
        Bucket bucket = ring.get(index);
        if (bucket == null) {
            Bucket replacement = new Bucket(dimensions);
            if (ring.compareAndSet(index, null, replacement)) bucket = replacement;
            else bucket = ring.get(index);
        }
        bucket.mark(sequence, dimension, amount);
    }

    public Snapshot snapshot() {
        long sampleTime = 0;
        for (int attempt = 0; attempt < 3; attempt++) {
            long elapsed = nanoClock.getAsLong() - startedNanos;
            if (elapsed < 0) return unavailable(epochClock.getAsLong(), -1);
            long endSequence = elapsed / BUCKET_NANOS;
            sampleTime = epochClock.getAsLong() - (elapsed % BUCKET_NANOS) / 1_000_000;
            if (endSequence < WINDOW_BUCKETS) return unavailable(sampleTime, endSequence);
            long firstSequence = endSequence - WINDOW_BUCKETS;
            double[] totals = new double[dimensions];
            boolean raced = false;
            for (int index = 0; index < RING_SIZE; index++) {
                Bucket bucket = ring.get(index);
                if (bucket == null) continue;
                if (!bucket.accumulate(firstSequence, endSequence, totals)) { raced = true; break; }
            }
            if (!raced) {
                List<Double> rates = new ArrayList<>(dimensions);
                for (double total : totals) rates.add(total);
                return new Snapshot(rates, sampleTime, 1000, true, endSequence);
            }
        }
        return unavailable(sampleTime, -1);
    }

    private Snapshot unavailable(long sampleTime, long sequence) {
        return new Snapshot(Collections.nCopies(dimensions, 0D), sampleTime, 0, false, sequence);
    }

    private static final class Bucket {
        private long sequence = -1;
        private final long[] counts;
        private boolean overflow;
        Bucket(int dimensions) { counts = new long[dimensions]; }

        synchronized void mark(long next, int dimension, long amount) {
            if (next < sequence) return;
            // Reuse fixed slots without letting delayed writers corrupt a newer generation.
            if (next > sequence) { Arrays.fill(counts, 0); sequence = next; overflow = false; }
            if (!overflow) {
                long total = counts[dimension] + amount;
                if (total < 0) overflow = true;
                else counts[dimension] = total;
            }
        }

        synchronized boolean accumulate(long first, long end, double[] totals) {
            if (sequence > end) return false;
            if (sequence >= first && sequence < end) {
                if (overflow) return false;
                for (int index = 0; index < counts.length; index++) totals[index] += counts[index];
            }
            return true;
        }
    }

    /** All dimensions share one completed one-second window; check ready before consuming rates. */
    public record Snapshot(List<Double> rates, long sampleTime, long windowMillis, boolean ready, long windowSequence) {
        public Snapshot { rates = List.copyOf(rates); }
    }
}
