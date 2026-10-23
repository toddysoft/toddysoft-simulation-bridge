// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.engineio.demos;

import com.toddysoft.engineio.MemoryChanges;
import com.toddysoft.engineio.MemoryGroup;
import com.toddysoft.engineio.MemoryMap;
import com.toddysoft.engineio.MemoryMapTimeoutException;
import com.toddysoft.engineio.ValueChange;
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
 * moment Factory I/O released it, and the gaps between those moments are multiples of its period.
 * Polling faster ({@code --interval-us 100}) catches more of them.
 */
final class RateDemo {

    record Options(int durationSeconds, long intervalMicros, Path csv, int top, double contentionMicros) {

        static Options parse(String[] args) {
            int duration = 30;
            long interval = 1000;
            Path csv = null;
            int top = 5;
            double contention = 5;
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
    private static final long BIN_NANOS = 500_000L;
    private static final long MAX_GAP_NANOS = 1_000_000_000L;

    /**
     * Estimates the other side's locking period from the moments our contended polls got the mutex:
     * the most common gap (0.5 ms bins), refined to the median of the gaps within 20 % of it, plus the
     * share of all gaps that are close to a whole multiple of that period as a plausibility check.
     */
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
        long[] gaps = new long[Math.max(0, eventCount - 1)];
        int gapCount = 0;
        for (int i = 1; i < eventCount; i++) {
            long gap = events[i] - events[i - 1];
            if (gap <= MAX_GAP_NANOS) {
                gaps[gapCount++] = gap;
            }
        }
        if (gapCount < 10) {
            out.println("  Too few contended polls to estimate a period; try a smaller --interval-us or --contention-us.");
            return;
        }
        gaps = Arrays.copyOf(gaps, gapCount);
        Arrays.sort(gaps);
        Map<Long, Integer> bins = new HashMap<>();
        for (long gap : gaps) {
            bins.merge(gap / BIN_NANOS, 1, Integer::sum);
        }
        List<Map.Entry<Long, Integer>> ranked = new ArrayList<>(bins.entrySet());
        ranked.sort(Map.Entry.<Long, Integer>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()));
        double mode = (ranked.get(0).getKey() + 0.5) * BIN_NANOS;
        long[] near = Arrays.stream(gaps).filter(g -> g >= mode * 0.8 && g <= mode * 1.2).toArray();
        double period = near[near.length / 2];
        int multiples = 0;
        for (long gap : gaps) {
            double k = Math.max(1, Math.round(gap / period));
            if (Math.abs(gap - k * period) <= 0.1 * period) {
                multiples++;
            }
        }
        out.printf(Locale.ROOT, "  Estimated period: %.2f ms (%.1f Hz), from %d gaps; %d %% of all gaps are within "
                + "10 %% of a multiple%n", period / 1e6, 1e9 / period, gapCount, Math.round(100.0 * multiples / gapCount));
        StringBuilder top = new StringBuilder("  Most common gaps:");
        for (Map.Entry<Long, Integer> e : ranked.subList(0, Math.min(5, ranked.size()))) {
            top.append(String.format(Locale.ROOT, " %.1f-%.1f ms (%d)", e.getKey() * BIN_NANOS / 1e6,
                    (e.getKey() + 1) * BIN_NANOS / 1e6, e.getValue()));
        }
        out.println(top);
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
