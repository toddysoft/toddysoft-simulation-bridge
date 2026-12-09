// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio.demos;

import com.toddysoft.simulationbridge.factoryio.engineio.MemoryChanges;
import com.toddysoft.simulationbridge.factoryio.engineio.MemoryGroup;
import com.toddysoft.simulationbridge.factoryio.engineio.MemoryMap;
import com.toddysoft.simulationbridge.factoryio.engineio.MemoryMapTimeoutException;
import com.toddysoft.simulationbridge.factoryio.engineio.ValueChange;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Measures how often Factory I/O's values actually change and how long the shared mutex is waited
 * for and held. Polls in a spin loop, so it isn't limited by the Windows timer, and keeps one CPU
 * core busy while running.
 *
 * <p>Two ways to find Factory I/O's exchange period: the median interval between changes of a point
 * that changes on every exchange, and, independent of any values, mutex contention. Factory I/O locks
 * the mutex on every exchange; a poll that has to wait (longer than {@code --contention-us}) marks the
 * moment Factory I/O released it, and the differences between those moments are multiples of its
 * period (see {@link #estimatePeriod}). Polling faster ({@code --interval-us 100}) catches more of
 * them; the analog-sensor method is the more reliable one.
 */
final class RateDemo {

    record Options(int durationSeconds, long intervalMicros, Path csv, int top, double contentionMicros) {

        static Options parse(String[] args) {
            int duration = 30;
            long interval = 1000;
            Path csv = null;
            int top = 5;
            double contention = 20;
            for (int i = 0; i < args.length; i++) {
                String arg = args[i];
                if (i + 1 >= args.length) {
                    throw new IllegalArgumentException("missing value for " + arg);
                }
                String value = args[++i];
                try {
                    switch (arg) {
                        case "--duration" -> duration = Integer.parseInt(value);
                        case "--interval-us" -> interval = Long.parseLong(value);
                        case "--csv" -> csv = Path.of(value);
                        case "--top" -> top = Integer.parseInt(value);
                        case "--contention-us" -> contention = Double.parseDouble(value);
                        default -> throw new IllegalArgumentException("unknown option " + arg);
                    }
                } catch (NumberFormatException e) {
                    throw new IllegalArgumentException("not a number for " + arg + ": " + value);
                }
            }
            if (duration <= 0 || interval < 0 || top <= 0 || !(contention > 0)) {
                throw new IllegalArgumentException(
                        "--duration, --top and --contention-us must be positive, --interval-us >= 0");
            }
            return new Options(duration, interval, csv, top, contention);
        }
    }

    /** Change statistics of one point. */
    private static final class PointStats {
        final String label;
        long changes;
        long lastNanos = -1;
        long[] intervals = new long[64];
        int intervalCount;

        PointStats(String label) {
            this.label = label;
        }

        void record(long nanos) {
            changes++;
            if (lastNanos >= 0) {
                if (intervalCount == intervals.length) {
                    intervals = Arrays.copyOf(intervals, intervals.length * 2);
                }
                intervals[intervalCount++] = nanos - lastNanos;
            }
            lastNanos = nanos;
        }
    }

    private RateDemo() {
    }

    static void run(Options options) throws IOException {
        try (MemoryMap map = MemoryMap.open()) {
            measure(map, options, System.out);
        }
    }

    /** Runs the measurement on an open map and prints the report to {@code out}. */
    static void measure(MemoryMap map, Options options, PrintStream out) throws IOException {
        Map<String, PointStats> stats = new HashMap<>();
        List<String> csvLines = options.csv() != null ? new ArrayList<>() : null;
        boolean[] measuring = {false};

        for (MemoryGroup group : MemoryGroup.values()) {
            map.addListener(group, changes -> {
                if (measuring[0]) {
                    record(changes, System.nanoTime(), stats, csvLines);
                }
            });
        }
        map.update(); // initial state, not counted
        measuring[0] = true;

        long intervalNanos = options.intervalMicros() * 1_000L;
        long durationNanos = options.durationSeconds() * 1_000_000_000L;
        int capacity = (int) Math.min(50_000_000L,
                durationNanos / Math.max(intervalNanos, 20_000L) + 10_000);
        long[] waits = new long[capacity];
        long[] holds = new long[capacity];
        long[] acquired = new long[capacity];
        int samples = 0;
        long polls = 0;
        long timeouts = 0;

        out.printf(Locale.ROOT, "Measuring for %d s, target poll interval %d us...%n",
                options.durationSeconds(), options.intervalMicros());
        long start = System.nanoTime();
        long next = start;
        long end = start + durationNanos;
        while (System.nanoTime() < end) {
            try {
                long before = System.nanoTime();
                map.update();
                polls++;
                if (samples < capacity) {
                    waits[samples] = map.lastLockWaitNanos();
                    holds[samples] = map.lastLockHoldNanos();
                    acquired[samples] = before + waits[samples];
                    samples++;
                }
            } catch (MemoryMapTimeoutException e) {
                timeouts++;
            }
            next += intervalNanos;
            while (System.nanoTime() < next) {
                Thread.onSpinWait();
            }
        }
        double seconds = (System.nanoTime() - start) / 1e9;
        measuring[0] = false;

        out.printf(Locale.ROOT, "%nPolls: %d in %.1f s = %.0f polls/s%n", polls, seconds, polls / seconds);
        printPercentiles(out, "Lock wait", waits, samples);
        printPercentiles(out, "Lock hold", holds, samples);
        out.printf(Locale.ROOT, "Timeouts: %d, abandoned mutex acquisitions: %d%n", timeouts, map.abandonedCount());
        printContention(out, options, waits, acquired, samples);

        List<PointStats> ranked = new ArrayList<>(stats.values());
        ranked.sort(Comparator.comparingLong((PointStats s) -> s.changes).reversed());
        out.printf(Locale.ROOT, "%nMost frequently changing points (top %d of %d changing):%n", options.top(), ranked.size());
        if (ranked.isEmpty()) {
            out.println("  none - is the simulation running?");
        }
        for (PointStats s : ranked.subList(0, Math.min(options.top(), ranked.size()))) {
            long[] intervals = Arrays.copyOf(s.intervals, s.intervalCount);
            Arrays.sort(intervals);
            if (intervals.length == 0) {
                out.printf(Locale.ROOT, "  %-40s %6d changes%n", s.label, s.changes);
            } else {
                out.printf(Locale.ROOT, "  %-40s %6d changes, interval min %.2f ms, median %.2f ms%n", s.label, s.changes,
                        intervals[0] / 1e6, intervals[intervals.length / 2] / 1e6);
            }
        }
        out.println("\nNote: one CPU core was busy-polling during the measurement.");

        if (csvLines != null) {
            try (BufferedWriter writer = Files.newBufferedWriter(options.csv(), StandardCharsets.UTF_8)) {
                writer.write("nanoTime,group,type,address,name,value\n");
                for (String line : csvLines) {
                    writer.write(line);
                    writer.write('\n');
                }
            }
            out.printf(Locale.ROOT, "Wrote %d changes to %s%n", csvLines.size(), options.csv().toAbsolutePath());
        }
    }

    private static void record(MemoryChanges changes, long nanos, Map<String, PointStats> stats, List<String> csv) {
        for (ValueChange c : changes.values()) {
            String key = c.group() + " " + c.type() + "(" + c.address() + ")";
            String label = c.name().isEmpty() ? key : key + " " + c.name();
            stats.computeIfAbsent(key, k -> new PointStats(label)).record(nanos);
            if (csv != null) {
                csv.add(nanos + "," + c.group() + "," + c.type() + "," + c.address() + "," + csvField(c.name()) + ","
                        + csvField(String.valueOf(c.newValue())));
            }
        }
    }

    private static String csvField(String s) {
        return s.contains(",") || s.contains("\"") ? "\"" + s.replace("\"", "\"\"") + "\"" : s;
    }

    /** Contended polls closer together than this belong to the same lock acquisition by the other side. */
    private static final long BURST_NANOS = 1_000_000L;
    /** Shortest period looked for; scheduling noise on our side dominates below it. */
    private static final long MIN_PERIOD_NANOS = 2_000_000L;
    /** Longest period looked for. */
    private static final long MAX_PERIOD_NANOS = 100_000_000L;
    private static final long BIN_NANOS = 500_000L;
    /** Bins on each side of a bin that form its local background. */
    private static final int BACKGROUND_BINS = 10;
    /** Score from which a bin counts as a clear peak. */
    static final double CLEAR_SCORE = 5;

    /** Result of {@link #estimatePeriod}: the period, how clearly it stands out, and the strongest bins. */
    record PeriodEstimate(double periodNanos, double score, long differences, List<String> strongest) {
    }

    static void printContention(PrintStream out, Options options, long[] waits, long[] acquired, int count) {
        long threshold = (long) (options.contentionMicros() * 1_000);
        long[] events = new long[count];
        long[] contendedWaits = new long[count];
        int eventCount = 0;
        int contended = 0;
        for (int i = 0; i < count; i++) {
            if (waits[i] > threshold) {
                contendedWaits[contended++] = waits[i];
                if (eventCount == 0 || acquired[i] - events[eventCount - 1] >= BURST_NANOS) {
                    events[eventCount++] = acquired[i];
                }
            }
        }
        out.printf(Locale.ROOT, "%nMutex contention (wait > %.1f us): %d of %d polls, %d distinct acquisitions%n",
                options.contentionMicros(), contended, count, eventCount);
        if (contended > 0) {
            printPercentiles(out, "  Contended wait (about the other side's hold time)", contendedWaits, contended);
        }
        PeriodEstimate estimate = estimatePeriod(Arrays.copyOf(events, eventCount));
        if (estimate == null) {
            out.println("  Too few contended polls to estimate a period; try a smaller --interval-us or --contention-us.");
            return;
        }
        out.printf(Locale.ROOT, "  Estimated period: %.2f ms (%.1f Hz), peak score %.1f, from %d time differences "
                + "between %d and %d ms%n", estimate.periodNanos() / 1e6, 1e9 / estimate.periodNanos(),
                estimate.score(), estimate.differences(), MIN_PERIOD_NANOS / 1_000_000, MAX_PERIOD_NANOS / 1_000_000);
        out.println("  Most significant differences: " + String.join(" ", estimate.strongest()));
        if (estimate.score() < CLEAR_SCORE) {
            out.println("  The peak is weak; the estimate may be noise. Compare with a run while the other side is idle.");
        }
    }

    /**
     * Estimates the period of the other side's lock acquisitions from the moments ({@code events},
     * ascending, nanoseconds) at which our contended polls got the mutex; {@code null} if there are
     * too few.
     *
     * <p>Histograms the time differences between <em>all</em> pairs of moments up to 100 ms apart
     * (0.5 ms bins, from 2 ms), not only between neighbours: a noise event between two real
     * acquisitions splits their gap but leaves their pair difference intact. Noise gives a smooth
     * background; real acquisitions add narrow peaks at the period and its multiples. Each bin,
     * together with its two neighbours, is scored against its local background (the median of the
     * bins up to 5 ms around it, at least the overall average):
     * {@code (count - background) / sqrt(background + 1)}. The best-scoring bin is taken, or the
     * shortest submultiple of it that is a clear peak and whose multiples up to the best bin are all
     * clear peaks too. The period is the median of the differences in that bin and its neighbours.
     *
     * <p>Reliable when most of the other side's acquisitions are caught (poll faster than it holds the
     * lock); with sparse hits and bursty noise it can be confidently wrong.
     */
    static PeriodEstimate estimatePeriod(long[] events) {
        int binCount = (int) (MAX_PERIOD_NANOS / BIN_NANOS);
        int first = (int) (MIN_PERIOD_NANOS / BIN_NANOS);
        long[] bins = new long[binCount];
        long differences = 0;
        for (int i = 0; i < events.length; i++) {
            for (int j = i + 1; j < events.length; j++) {
                long diff = events[j] - events[i];
                if (diff >= MAX_PERIOD_NANOS) {
                    break;
                }
                if (diff >= MIN_PERIOD_NANOS) {
                    bins[(int) (diff / BIN_NANOS)]++;
                    differences++;
                }
            }
        }
        if (differences < 20) {
            return null;
        }
        double floor = 3.0 * differences / (binCount - first);
        double[] score = new double[binCount];
        int peak = first;
        for (int b = first; b < binCount; b++) {
            score[b] = score(bins, b, first, floor);
            if (score[b] > score[peak]) {
                peak = b;
            }
        }
        int best = peak;
        for (int d = 2; d <= 5; d++) {
            int candidate = (int) Math.round((peak + 0.5) / d - 0.5);
            if (candidate < first) {
                break;
            }
            for (int c = Math.max(first, candidate - 1); c <= candidate + 1; c++) {
                if (score[c] >= CLEAR_SCORE && score[c] >= score[peak] / 2 && multiplesPeaked(score, c, d, first)) {
                    best = c;
                    break;
                }
            }
        }
        long low = Math.max(first, best - 1) * BIN_NANOS;
        long high = (Math.min(binCount - 1, best + 1) + 1) * BIN_NANOS;
        List<Long> near = new ArrayList<>();
        for (int i = 0; i < events.length; i++) {
            for (int j = i + 1; j < events.length && events[j] - events[i] < high; j++) {
                if (events[j] - events[i] >= low) {
                    near.add(events[j] - events[i]);
                }
            }
        }
        near.sort(null);
        Integer[] order = new Integer[binCount - first];
        for (int b = first; b < binCount; b++) {
            order[b - first] = b;
        }
        Arrays.sort(order, Comparator.comparingDouble((Integer b) -> score[b]).reversed().thenComparing(b -> b));
        List<String> strongest = new ArrayList<>();
        for (int k = 0; k < Math.min(5, order.length); k++) {
            int b = order[k];
            strongest.add(String.format(Locale.ROOT, "%.1f-%.1f ms (%d, score %.1f)", b * BIN_NANOS / 1e6,
                    (b + 1) * BIN_NANOS / 1e6, bins[b], score[b]));
        }
        return new PeriodEstimate(near.get(near.size() / 2), score[best], differences, strongest);
    }

    /** Whether the 2nd to {@code d}-th multiples of bin {@code c} all have a clear peak within one bin. */
    private static boolean multiplesPeaked(double[] score, int c, int d, int first) {
        for (int k = 2; k <= d; k++) {
            int m = (int) Math.round((c + 0.5) * k - 0.5);
            double bestNear = Double.NEGATIVE_INFINITY;
            for (int i = Math.max(first, m - 1); i <= Math.min(score.length - 1, m + 1); i++) {
                bestNear = Math.max(bestNear, score[i]);
            }
            if (bestNear < CLEAR_SCORE) {
                return false;
            }
        }
        return true;
    }

    /** How far bin {@code b} and its neighbours stand out from the local background, in standard deviations. */
    private static double score(long[] bins, int b, int first, double floor) {
        long count = 0;
        for (int i = Math.max(first, b - 1); i <= Math.min(bins.length - 1, b + 1); i++) {
            count += bins[i];
        }
        long[] around = new long[2 * BACKGROUND_BINS];
        int n = 0;
        for (int i = Math.max(first, b - BACKGROUND_BINS); i <= Math.min(bins.length - 1, b + BACKGROUND_BINS); i++) {
            if (Math.abs(i - b) > 1) {
                around[n++] = bins[i];
            }
        }
        Arrays.sort(around, 0, n);
        double background = Math.max(floor, n == 0 ? 0 : 3.0 * around[n / 2]);
        return (count - background) / Math.sqrt(background + 1);
    }

    private static void printPercentiles(PrintStream out, String label, long[] values, int count) {
        if (count == 0) {
            out.printf(Locale.ROOT, "%s: no samples%n", label);
            return;
        }
        long[] sorted = Arrays.copyOf(values, count);
        Arrays.sort(sorted);
        out.printf(Locale.ROOT, "%s: p50 %.1f us, p99 %.1f us, max %.1f us%n", label,
                sorted[count / 2] / 1e3, sorted[(int) Math.min(count - 1, (long) (count * 0.99))] / 1e3,
                sorted[count - 1] / 1e3);
    }
}
