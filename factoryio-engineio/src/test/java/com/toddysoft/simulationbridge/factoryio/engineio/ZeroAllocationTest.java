// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.toddysoft.simulationbridge.factoryio.engineio.shm.HeapSharedMemory;
import com.toddysoft.simulationbridge.factoryio.engineio.shm.RawMemoryAccess;
import java.lang.management.ManagementFactory;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;

/** An update without changes allocates nothing in steady state. */
class ZeroAllocationTest {

    private static final com.sun.management.ThreadMXBean THREADS =
            (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();

    private static long allocatedBy(Runnable action) {
        long calibrationStart = THREADS.getCurrentThreadAllocatedBytes();
        long overhead = THREADS.getCurrentThreadAllocatedBytes() - calibrationStart;
        long before = THREADS.getCurrentThreadAllocatedBytes();
        action.run();
        return Math.max(0, THREADS.getCurrentThreadAllocatedBytes() - before - overhead);
    }

    @Test
    void noChangeUpdateDoesNotAllocate() {
        List<Throwable> errors = new CopyOnWriteArrayList<>();
        try (HeapSharedMemory sm = new HeapSharedMemory();
             MemoryMap map = new MemoryMap(sm, MemoryMapOptions.builder().errorHandler(errors::add).build())) {
            RawMemoryAccess raw = new RawMemoryAccess(sm);
            // realistic content: names and values in several blocks
            for (int a = 0; a < 64; a++) {
                raw.writeName(MemoryGroup.INPUT, DataType.BIT, a, "Sensor " + a);
                raw.writeBit(MemoryGroup.INPUT, a, a % 2 == 0);
                raw.writeName(MemoryGroup.OUTPUT, DataType.FLOAT, a, "Actuator " + a);
                raw.writeFloat(MemoryGroup.OUTPUT, a, a * 0.5f);
            }
            map.update(); // initial state
            // a registered listener that must never fire
            map.addListener(MemoryGroup.INPUT, e -> {
                throw new AssertionError("no changes expected");
            });

            for (int i = 0; i < 20_000; i++) {
                map.update();
            }
            // A one-off JVM allocation can land in any single round; an allocation per update shows
            // up in every round, so the quietest round decides.
            long[] rounds = new long[5];
            for (int r = 0; r < rounds.length; r++) {
                rounds[r] = allocatedBy(() -> {
                    for (int i = 0; i < 10_000; i++) {
                        map.update();
                    }
                });
            }
            long quietest = Arrays.stream(rounds).min().orElseThrow();
            assertEquals(0L, quietest / 10_000, "bytes per 10,000 updates, per round: " + Arrays.toString(rounds));
            assertTrue(errors.isEmpty(), errors.toString());

            // control: the measurement does see allocation when there are changes
            map.addListener(MemoryGroup.OUTPUT, e -> { });
            long withChanges = allocatedBy(() -> {
                for (int i = 0; i < 100; i++) {
                    map.intValue(MemoryGroup.MEMORY, 0).set(i + 1);
                    raw.writeInt(MemoryGroup.OUTPUT, 0, i + 1);
                    map.update();
                }
            });
            assertTrue(withChanges > 0, "measurement must detect allocations");
        }
    }
}
