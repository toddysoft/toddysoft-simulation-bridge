// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio.demos;

import com.toddysoft.simulationbridge.factoryio.engineio.MemoryBit;
import com.toddysoft.simulationbridge.factoryio.engineio.MemoryGroup;
import com.toddysoft.simulationbridge.factoryio.engineio.MemoryMap;

/**
 * Mirrors the SDK "Read Sample": reads Diffuse Sensor 1 (inputs bit 0) once.
 * Use the saved scene "SDK Read Sample" with the driver set to None.
 */
final class ReadDemo {

    private ReadDemo() {
    }

    static void run() {
        try (MemoryMap map = MemoryMap.open()) {
            MemoryBit diffuseSensor = map.bit(MemoryGroup.INPUT, 0);
            // update() is the only call that reads shared memory.
            map.update();
            System.out.println("Diffuse Sensor 1 value: " + diffuseSensor.get());
            System.out.println("Tag name of inputs bit 0: "
                    + (diffuseSensor.hasName() ? diffuseSensor.name() : "(none)"));
        }
    }
}
