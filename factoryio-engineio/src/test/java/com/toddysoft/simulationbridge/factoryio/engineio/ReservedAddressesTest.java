// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio;

import static com.toddysoft.simulationbridge.factoryio.engineio.MemoryGroup.INPUT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.toddysoft.simulationbridge.factoryio.engineio.shm.HeapSharedMemory;
import com.toddysoft.simulationbridge.factoryio.engineio.shm.RawMemoryAccess;
import org.junit.jupiter.api.Test;

class ReservedAddressesTest {

    @Test
    void readsReservedInputs() {
        try (HeapSharedMemory sm = new HeapSharedMemory(); MemoryMap map = new MemoryMap(sm)) {
            RawMemoryAccess raw = new RawMemoryAccess(sm);
            raw.writeBit(INPUT, 496, true);
            raw.writeBit(INPUT, 498, true);
            raw.writeFloat(INPUT, 240, 2.0f);
            assertFalse(map.isRunning());
            map.update();
            assertTrue(map.isRunning());
            assertFalse(map.isPaused());
            assertTrue(map.isResetting());
            assertEquals(2.0f, map.timeScale());
        }
    }

    @Test
    void writesReservedOutputs() {
        try (HeapSharedMemory sm = new HeapSharedMemory(); MemoryMap map = new MemoryMap(sm)) {
            RawMemoryAccess raw = new RawMemoryAccess(sm);
            map.setRun(true);
            map.setPause(true);
            map.setReset(true);
            map.setCameraIndex(3);
            map.update();
            assertTrue(raw.readBit(MemoryGroup.OUTPUT, 496));
            assertTrue(raw.readBit(MemoryGroup.OUTPUT, 497));
            assertTrue(raw.readBit(MemoryGroup.OUTPUT, 498));
            assertEquals(3, raw.readInt(MemoryGroup.OUTPUT, 240));
            map.setPause(false);
            map.update();
            assertFalse(raw.readBit(MemoryGroup.OUTPUT, 497));
        }
    }
}
