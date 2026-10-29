// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio.demos;

import com.toddysoft.simulationbridge.factoryio.engineio.MemoryChanges;
import com.toddysoft.simulationbridge.factoryio.engineio.MemoryGroup;
import com.toddysoft.simulationbridge.factoryio.engineio.MemoryMap;
import com.toddysoft.simulationbridge.factoryio.engineio.NameChange;
import com.toddysoft.simulationbridge.factoryio.engineio.ValueChange;
import java.io.IOException;

/**
 * Mirrors the SDK "Event Sample": prints name and value changes of inputs and outputs.
 * Add, rename and remove tags in Factory I/O to see name changes (no saved scene needed).
 */
final class EventsDemo {

    private EventsDemo() {
    }

    static void run() throws IOException, InterruptedException {
        try (MemoryMap map = MemoryMap.open()) {
            map.addListener(MemoryGroup.INPUT, EventsDemo::print);
            map.addListener(MemoryGroup.OUTPUT, EventsDemo::print);
            System.out.println("Press Enter to exit...");
            // Factory I/O typically updates every 16 ms.
            while (System.in.available() == 0) {
                map.update();
                Thread.sleep(16);
            }
        }
    }

    private static void print(MemoryChanges changes) {
        for (NameChange c : changes.names()) {
            if (c.newName().isEmpty()) {
                System.out.printf("%s %s(%d) name cleared%n", c.group(), c.type(), c.address());
            } else {
                System.out.printf("%s %s(%d) name changed to: %s%n", c.group(), c.type(), c.address(), c.newName());
            }
        }
        for (ValueChange c : changes.values()) {
            System.out.printf("%s %s(%d) value changed to: %s%n", c.group(), c.type(), c.address(), c.newValue());
        }
    }
}
