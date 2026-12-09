// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.toddysoft.simulationbridge.factoryio.engineio.shm.HeapSharedMemory;
import com.toddysoft.simulationbridge.factoryio.engineio.shm.LockResult;
import com.toddysoft.simulationbridge.factoryio.engineio.shm.RawMemoryAccess;
import org.junit.jupiter.api.Test;

class StatisticsTest {

    @Test
    void countersAndTimings() throws Exception {
        try (HeapSharedMemory sm = new HeapSharedMemory(); MemoryMap map = new MemoryMap(sm)) {
            map.update();
            assertEquals(1, map.updateCount());
            assertTrue(map.lastLockWaitNanos() >= 0);
            assertTrue(map.lastLockHoldNanos() > 0, "copying 1.3 MB takes measurable time");

            sm.simulateNextLock(LockResult.TIMED_OUT);
            assertThrows(MemoryMapTimeoutException.class, map::update);
            assertEquals(1, map.timeoutCount());
            assertEquals(1, map.updateCount());

            sm.simulateNextLock(LockResult.ABANDONED);
            map.update();
            assertEquals(1, map.abandonedCount());
            assertEquals(2, map.updateCount());
        }
    }

    @Test
    void holdTimeExcludesListenerTime() {
        try (HeapSharedMemory sm = new HeapSharedMemory(); MemoryMap map = new MemoryMap(sm)) {
            map.addListener(MemoryGroup.INPUT, e -> {
                try {
                    Thread.sleep(50);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
            });
            new RawMemoryAccess(sm).writeBit(MemoryGroup.INPUT, 0, true);
            long start = System.nanoTime();
            map.update();
            assertTrue(System.nanoTime() - start >= 50_000_000L, "listener ran");
            assertTrue(map.lastLockHoldNanos() < 50_000_000L, "hold: " + map.lastLockHoldNanos());
        }
    }
}
