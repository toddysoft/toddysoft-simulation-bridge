// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.engineio.demos;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.toddysoft.engineio.DataType;
import com.toddysoft.engineio.MemoryGroup;
import com.toddysoft.engineio.MemoryMap;
import com.toddysoft.engineio.shm.HeapSharedMemory;
import com.toddysoft.engineio.shm.RawMemoryAccess;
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
        assertEquals(new RateDemo.Options(30, 1000, null, 5, 5.0), RateDemo.Options.parse(new String[0]));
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
    void detectsTheLockPeriodFromContention() throws Exception {
        try (HeapSharedMemory sm = new HeapSharedMemory(); MemoryMap map = new MemoryMap(sm)) {
            AtomicBoolean stop = new AtomicBoolean();
            // A fake Factory I/O that changes no values but locks every 16 ms for about 300 us.
            Thread simulation = Thread.ofPlatform().start(() -> {
                long next = System.nanoTime();
                while (!stop.get()) {
                    sm.lock(java.time.Duration.ofSeconds(1));
                    long until = System.nanoTime() + 300_000L;
                    while (System.nanoTime() < until) {
                        Thread.onSpinWait();
                    }
                    sm.unlock();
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
            String report = buffer.toString(StandardCharsets.UTF_8);
            Matcher m = Pattern.compile("Estimated period: ([\\d.]+) ms").matcher(report);
            assertTrue(m.find(), report);
            assertEquals(16.0, Double.parseDouble(m.group(1)), 1.0, report);
        }
    }
}
