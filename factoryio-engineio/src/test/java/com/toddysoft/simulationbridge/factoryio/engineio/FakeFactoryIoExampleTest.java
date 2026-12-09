// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.toddysoft.simulationbridge.factoryio.engineio.shm.HeapSharedMemory;
import com.toddysoft.simulationbridge.factoryio.engineio.shm.RawMemoryAccess;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;

/**
 * Example of testing application logic without Windows or Factory I/O: {@link RawMemoryAccess}
 * plays Factory I/O on a {@link HeapSharedMemory}, while the application uses a normal
 * {@link MemoryMap}.
 */
class FakeFactoryIoExampleTest {

    /** The "application": mirrors the diffuse sensor to the conveyor. */
    static void wire(MemoryMap map) {
        MemoryBit conveyor = map.bit(MemoryGroup.OUTPUT, 0);
        map.addListener(MemoryGroup.INPUT, changes -> {
            for (ValueChange c : changes.values()) {
                if (c.type() == DataType.BIT && c.name().equals("Diffuse Sensor 1")) {
                    conveyor.set(c.newValueAsBoolean());
                }
            }
        });
    }

    @Test
    void conveyorFollowsTheSensor() {
        try (HeapSharedMemory sm = new HeapSharedMemory(); MemoryMap map = new MemoryMap(sm)) {
            RawMemoryAccess factoryIo = new RawMemoryAccess(sm);
            factoryIo.writeName(MemoryGroup.INPUT, DataType.BIT, 0, "Diffuse Sensor 1");
            factoryIo.writeName(MemoryGroup.OUTPUT, DataType.BIT, 0, "Conveyor");
            wire(map);

            factoryIo.writeBit(MemoryGroup.INPUT, 0, true);
            map.update(); // sees the sensor, the listener sets the conveyor
            map.update(); // writes the conveyor
            assertTrue(factoryIo.readBit(MemoryGroup.OUTPUT, 0));

            factoryIo.writeBit(MemoryGroup.INPUT, 0, false);
            map.update();
            map.update();
            assertFalse(factoryIo.readBit(MemoryGroup.OUTPUT, 0));
        }
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void realSharedMemoryIsWindowsOnly() {
        assertThrows(UnsupportedOperationException.class, MemoryMap::open);
    }
}
