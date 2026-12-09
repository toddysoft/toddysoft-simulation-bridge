// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio;

import static com.toddysoft.simulationbridge.factoryio.engineio.MemoryGroup.OUTPUT;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.toddysoft.simulationbridge.factoryio.engineio.shm.HeapSharedMemory;
import com.toddysoft.simulationbridge.factoryio.engineio.shm.LockResult;
import com.toddysoft.simulationbridge.factoryio.engineio.shm.RawMemoryAccess;
import java.lang.foreign.ValueLayout;
import org.junit.jupiter.api.Test;

class PendingWritesOnTimeoutTest {

    @Test
    void writesSurviveATimedOutUpdate() {
        try (HeapSharedMemory sm = new HeapSharedMemory(); MemoryMap map = new MemoryMap(sm)) {
            map.intValue(OUTPUT, 9).set(77);
            map.bit(OUTPUT, 9).setName("Valve");
            byte[] before = sm.segment().toArray(ValueLayout.JAVA_BYTE);
            sm.simulateNextLock(LockResult.TIMED_OUT);
            assertThrows(MemoryMapTimeoutException.class, map::update);
            assertArrayEquals(before, sm.segment().toArray(ValueLayout.JAVA_BYTE));
            map.update();
            RawMemoryAccess raw = new RawMemoryAccess(sm);
            assertEquals(77, raw.readInt(OUTPUT, 9));
            assertEquals("Valve", raw.readName(OUTPUT, DataType.BIT, 9));
        }
    }
}
