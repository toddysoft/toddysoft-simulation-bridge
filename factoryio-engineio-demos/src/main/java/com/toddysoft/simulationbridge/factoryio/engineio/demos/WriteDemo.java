// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio.demos;

import com.toddysoft.simulationbridge.factoryio.engineio.MemoryBit;
import com.toddysoft.simulationbridge.factoryio.engineio.MemoryGroup;
import com.toddysoft.simulationbridge.factoryio.engineio.MemoryMap;

/**
 * Mirrors the SDK "Write Sample": switches the roller conveyor (outputs bit 0) on and off 10 times.
 * Use the saved scene "SDK Write Sample" with the driver set to None.
 */
final class WriteDemo {

    private WriteDemo() {
    }

    static void run() throws InterruptedException {
        try (MemoryMap map = MemoryMap.open()) {
            MemoryBit rollerConveyor = map.bit(MemoryGroup.OUTPUT, 0);
            for (int i = 0; i < 10; i++) {
                rollerConveyor.set(!rollerConveyor.get());
                // Before update() the value only lives in the local cache.
                System.out.println("Is the roller conveyor on? " + rollerConveyor.get());
                // update() writes it to shared memory.
                map.update();
                Thread.sleep(1000);
            }
        }
    }
}
