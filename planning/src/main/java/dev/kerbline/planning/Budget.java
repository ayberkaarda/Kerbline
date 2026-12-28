package dev.kerbline.planning;

import java.time.Duration;
import java.util.function.LongSupplier;

/**
 * How much a planning round may do. When it is used up, a strategy returns the best plan that it has.
 *
 * <p>The same snapshot, seed and number of iterations lead to the same plan, as long as the time is not over before.
 */
public final class Budget {

    private final long seed;
    private final int iterations;
    private final LongSupplier nanos;
    private final long end;

    private Budget(long seed, int iterations, LongSupplier nanos, long end) {
        this.seed = seed;
        this.iterations = iterations;
        this.nanos = nanos;
        this.end = end;
    }

    /** Whatever is used up first. The time starts now. */
    public static Budget of(long seed, int iterations, Duration time) {
        return of(seed, iterations, time, System::nanoTime);
    }

    static Budget of(long seed, int iterations, Duration time, LongSupplier nanos) {
        return new Budget(seed, iterations, nanos, nanos.getAsLong() + time.toNanos());
    }

    /** No limit of time, for results that have to be the same on every machine. */
    public static Budget of(long seed, int iterations) {
        return new Budget(seed, iterations, () -> 0, 1);
    }

    public long seed() {
        return seed;
    }

    public int iterations() {
        return iterations;
    }

    /** Whether the time is over. */
    public boolean isOver() {
        return nanos.getAsLong() - end >= 0;
    }
}
