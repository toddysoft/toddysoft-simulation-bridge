// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio;

import static com.toddysoft.simulationbridge.factoryio.engineio.MemoryGroup.INPUT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.toddysoft.simulationbridge.factoryio.engineio.shm.HeapSharedMemory;
import com.toddysoft.simulationbridge.factoryio.engineio.shm.LockResult;
import com.toddysoft.simulationbridge.factoryio.engineio.shm.RawMemoryAccess;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class UpdateTimeoutTest {

    @Test
    void timeoutThrowsAndLeavesCacheUnchanged() {
        try (HeapSharedMemory sm = new HeapSharedMemory(); MemoryMap map = new MemoryMap(sm)) {
            new RawMemoryAccess(sm).writeInt(INPUT, 0, 5);
            sm.simulateNextLock(LockResult.TIMED_OUT);
            assertThrows(MemoryMapTimeoutException.class, map::update);
            assertEquals(0, map.intValue(INPUT, 0).get());
            assertEquals(1, map.timeoutCount());
            map.update();
            assertEquals(5, map.intValue(INPUT, 0).get());
        }
    }

    @Test
    void abandonedLockIsTreatedAsAcquiredAndReported() {
        AtomicInteger handlerCalls = new AtomicInteger();
        try (HeapSharedMemory sm = new HeapSharedMemory();
             MemoryMap map = new MemoryMap(sm, MemoryMapOptions.builder()
                     .abandonedHandler(handlerCalls::incrementAndGet).build())) {
            new RawMemoryAccess(sm).writeInt(INPUT, 0, 5);
            sm.simulateNextLock(LockResult.ABANDONED);
            map.update();
            assertEquals(5, map.intValue(INPUT, 0).get());
            assertEquals(1, map.abandonedCount());
            assertEquals(1, handlerCalls.get());
        }
    }

    @Test
    void timeoutDefaultsAndValidation() {
        assertEquals(Duration.ofMillis(1000), MemoryMapOptions.builder().build().lockTimeout());
        assertEquals(Duration.ofMillis(5), MemoryMapOptions.builder().lockTimeout(Duration.ofMillis(5)).build().lockTimeout());
        assertThrows(IllegalArgumentException.class, () -> MemoryMapOptions.builder().lockTimeout(Duration.ZERO));
        assertThrows(IllegalArgumentException.class, () -> MemoryMapOptions.builder().lockTimeout(Duration.ofMillis(-1)));
    }
}
