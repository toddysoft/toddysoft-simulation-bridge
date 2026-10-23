// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package io.github.chrisdutz.engineio.demos;

import io.github.chrisdutz.engineio.MemoryChanges;
import io.github.chrisdutz.engineio.MemoryGroup;
import io.github.chrisdutz.engineio.MemoryMap;
import io.github.chrisdutz.engineio.MemoryMapTimeoutException;
import io.github.chrisdutz.engineio.ValueChange;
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
 * core busy while running. Use a running scene with a continuously changing analog sensor: the
 * median interval between its changes is the simulation step period.
 */
final class RateDemo {

    record Options(int durationSeconds, long intervalMicros, Path csv, int top) {

        static Options parse(String[] args) {
            int duration = 30;
            long interval = 1000;
            Path csv = null;
            int top = 5;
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
                        default -> throw new IllegalArgumentException("unknown option " + arg);
                    }
                } catch (NumberFormatException e) {
                    throw new IllegalArgumentException("not a number for " + arg + ": " + value);
                }
            }
            if (duration <= 0 || interval < 0 || top <= 0) {
                throw new IllegalArgumentException("--duration and --top must be positive, --interval-us >= 0");
            }
            return new Options(duration, interval, csv, top);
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
                map.update();
                polls++;
                if (samples < capacity) {
                    waits[samples] = map.lastLockWaitNanos();
                    holds[samples] = map.lastLockHoldNanos();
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
