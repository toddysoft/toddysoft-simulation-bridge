// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio.demos;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.toddysoft.simulationbridge.factoryio.engineio.DataType;
import com.toddysoft.simulationbridge.factoryio.engineio.MemoryGroup;
import com.toddysoft.simulationbridge.factoryio.engineio.MemoryMap;
import com.toddysoft.simulationbridge.factoryio.engineio.shm.HeapSharedMemory;
import com.toddysoft.simulationbridge.factoryio.engineio.shm.RawMemoryAccess;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Runs the rate meter against a fake Factory I/O that steps an analog sensor every 16 ms. */
class RateDemoTest {

    @Test
    void detectsTheStepPeriodOfAnAnalogSensor(@TempDir Path dir) throws Exception {
        try (HeapSharedMemory sm = new HeapSharedMemory(); MemoryMap map = new MemoryMap(sm)) {
            RawMemoryAccess factoryIo = new RawMemoryAccess(sm);
            factoryIo.writeName(MemoryGroup.INPUT, DataType.FLOAT, 0, "Level Meter");
            AtomicBoolean stop = new AtomicBoolean();
            Thread simulation = Thread.ofPlatform().start(() -> {
                long next = System.nanoTime();
                float level = 0;
                while (!stop.get()) {
                    factoryIo.writeFloat(MemoryGroup.INPUT, 0, level += 0.01f);
                    next += 16_000_000L;
                    LockSupport.parkNanos(next - System.nanoTime());
                }
            });
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            Path csv = dir.resolve("rate.csv");
            try {
                RateDemo.measure(map, RateDemo.Options.parse(new String[] {"--duration", "2", "--interval-us", "250",
                        "--csv", csv.toString()}), new PrintStream(buffer, true, StandardCharsets.UTF_8));
            } finally {
                stop.set(true);
                simulation.join();
            }
            String report = buffer.toString(StandardCharsets.UTF_8);
            Matcher m = Pattern.compile("INPUT FLOAT\\(0\\) Level Meter\\s+(\\d+) changes, interval min ([\\d.]+) ms, "
                    + "median ([\\d.]+) ms").matcher(report);
            assertTrue(m.find(), report);
            double median = Double.parseDouble(m.group(3));
            assertEquals(16.0, median, 1.0, report);
            assertTrue(report.contains("Lock hold: p50"), report);
            List<String> lines = Files.readAllLines(csv);
            assertEquals("nanoTime,group,type,address,name,value", lines.get(0));
            assertTrue(lines.size() > 100, "csv lines: " + lines.size());
        }
    }

    @Test
    void optionsValidation() {
        assertEquals(new RateDemo.Options(30, 1000, null, 5, 20.0), RateDemo.Options.parse(new String[0]));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> RateDemo.Options.parse(new String[] {"--duration"}));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> RateDemo.Options.parse(new String[] {"--top", "x"}));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> RateDemo.Options.parse(new String[] {"--duration", "0"}));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> RateDemo.Options.parse(new String[] {"--contention-us", "0"}));
    }

    @Test
    void reportsContentionAgainstALockingFakeFactoryIo() throws Exception {
        try (HeapSharedMemory sm = new HeapSharedMemory(); MemoryMap map = new MemoryMap(sm)) {
            AtomicBoolean stop = new AtomicBoolean();
            // A fake Factory I/O that changes no values but locks every 16 ms for about 300 us.
            Thread simulation = Thread.ofPlatform().start(() -> {
                long next = System.nanoTime();
                while (!stop.get()) {
                    holdLock(sm, 300_000L);
                    next += 16_000_000L;
                    LockSupport.parkNanos(next - System.nanoTime());
                }
            });
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            try {
                RateDemo.measure(map, RateDemo.Options.parse(new String[] {"--duration", "2", "--interval-us", "100",
                        "--contention-us", "50"}), new PrintStream(buffer, true, StandardCharsets.UTF_8));
            } finally {
                stop.set(true);
                simulation.join();
            }
            // The estimator's accuracy is covered by the deterministic tests below; thread timing on a
            // busy test machine is too irregular to assert the period here.
            String report = buffer.toString(StandardCharsets.UTF_8);
            assertTrue(report.contains("Mutex contention (wait > 50.0 us)"), report);
            assertTrue(report.contains("Estimated period: "), report);
        }
    }

    // ---- period estimator on synthetic event series ----------------------------------------------

    private static final double PERIOD_MS = 16.67;

    /**
     * 30 s of the other side's acquisitions every 16.67 ms (jitter 0.5 ms), each caught with
     * probability {@code caught}, plus noise: bursts starting at {@code noisePerMs} on average, each
     * of 1 + Exp(mean {@code burst}) events 1 to 3 ms apart; merged like the rate meter does.
     */
    private static long[] events(double caught, double noisePerMs, double burst, long seed) {
        java.util.Random random = new java.util.Random(seed);
        List<Double> times = new java.util.ArrayList<>();
        for (double t = random.nextGaussian(PERIOD_MS, 0.5); t < 30_000; t += random.nextGaussian(PERIOD_MS, 0.5)) {
            if (random.nextDouble() < caught) {
                times.add(t);
            }
        }
        if (noisePerMs > 0) {
            for (double t = -Math.log(1 - random.nextDouble()) / noisePerMs; t < 30_000;
                 t += -Math.log(1 - random.nextDouble()) / noisePerMs) {
                int n = 1 + (burst > 0 ? (int) (-Math.log(1 - random.nextDouble()) * burst) : 0);
                double u = t;
                for (int i = 0; i < n; i++) {
                    times.add(u);
                    u += 1 + 2 * random.nextDouble();
                }
            }
        }
        times.sort(null);
        List<Long> merged = new java.util.ArrayList<>();
        for (double t : times) {
            long nanos = (long) (t * 1e6);
            if (merged.isEmpty() || nanos - merged.get(merged.size() - 1) >= 1_000_000L) {
                merged.add(nanos);
            }
        }
        return merged.stream().mapToLong(Long::longValue).toArray();
    }

    private static void assertFindsThePeriod(long[] events) {
        RateDemo.PeriodEstimate estimate = RateDemo.estimatePeriod(events);
        assertTrue(estimate != null, "no estimate");
        assertEquals(PERIOD_MS, estimate.periodNanos() / 1e6, 1.0, estimate.toString());
        assertTrue(estimate.score() >= RateDemo.CLEAR_SCORE, estimate.toString());
    }

    @Test
    void estimatorFindsThePeriodWithoutNoise() {
        for (long seed = 0; seed < 5; seed++) {
            assertFindsThePeriod(events(0.3, 0, 0, seed));
        }
    }

    @Test
    void estimatorFindsThePeriodInHeavyRandomNoise() {
        // about 6,000 noise events against 1,800 real acquisitions
        for (long seed = 0; seed < 5; seed++) {
            assertFindsThePeriod(events(1.0, 0.2, 0, seed));
        }
    }

    @Test
    void estimatorFindsThePeriodInBurstyNoise() {
        // bursts of events 1-3 ms apart, as the scheduling noise on Windows looked
        for (long seed = 0; seed < 5; seed++) {
            assertFindsThePeriod(events(0.7, 0.03, 3, seed));
        }
    }

    @Test
    void estimatorFlagsRandomNoiseAsWeak() {
        for (long seed = 0; seed < 5; seed++) {
            RateDemo.PeriodEstimate estimate = RateDemo.estimatePeriod(events(0, 0.1, 0, seed));
            assertTrue(estimate.score() < RateDemo.CLEAR_SCORE, estimate.toString());
        }
    }

    @Test
    void estimatorNeedsEnoughEvents() {
        assertEquals(null, RateDemo.estimatePeriod(new long[] {0, 16_000_000L, 32_000_000L}));
    }

    private static void holdLock(HeapSharedMemory sm, long nanos) {
        sm.lock(java.time.Duration.ofSeconds(1));
        long until = System.nanoTime() + nanos;
        while (System.nanoTime() < until) {
            Thread.onSpinWait();
        }
        sm.unlock();
    }
}
