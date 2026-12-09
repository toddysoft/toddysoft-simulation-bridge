// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio;

import static com.toddysoft.simulationbridge.factoryio.engineio.MemoryGroup.OUTPUT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.toddysoft.simulationbridge.factoryio.engineio.shm.HeapSharedMemory;
import com.toddysoft.simulationbridge.factoryio.engineio.shm.RawMemoryAccess;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class LocalWriteWinsTest {

    @Test
    void localWriteWinsOverConcurrentSharedChangeAndProducesNoEvent() {
        try (HeapSharedMemory sm = new HeapSharedMemory(); MemoryMap map = new MemoryMap(sm)) {
            RawMemoryAccess raw = new RawMemoryAccess(sm);
            List<MemoryChanges> events = new ArrayList<>();
            map.addListener(OUTPUT, events::add);
            map.update();
            events.clear();

            raw.writeInt(OUTPUT, 5, 111);           // "Factory I/O" changes the point ...
            map.intValue(OUTPUT, 5).set(222);       // ... while the app sets it in the same cycle
            map.update();
            assertEquals(222, raw.readInt(OUTPUT, 5));
            assertEquals(222, map.intValue(OUTPUT, 5).get());
            assertTrue(events.isEmpty(), "no event for the app's own write: " + events);

            map.update();
            assertTrue(events.isEmpty(), "still no events: " + events);
        }
    }
}
