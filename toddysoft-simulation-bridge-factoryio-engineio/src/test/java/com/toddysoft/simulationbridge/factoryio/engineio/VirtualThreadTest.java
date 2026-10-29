// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class VirtualThreadTest {

    @Test
    void updateOnVirtualThreadIsRejectedBeforeTouchingTheMutex() throws Exception {
        ConcurrencyTest.CountingSharedMemory sm = new ConcurrencyTest.CountingSharedMemory();
        try (MemoryMap map = new MemoryMap(sm)) {
            AtomicReference<Throwable> thrown = new AtomicReference<>();
            Thread.ofVirtual().start(() -> {
                try {
                    map.update();
                } catch (Throwable t) {
                    thrown.set(t);
                }
            }).join();
            assertInstanceOf(IllegalStateException.class, thrown.get());
            assertTrue(thrown.get().getMessage().contains("platform thread"), thrown.get().getMessage());
            assertEquals(0, sm.maxHolders.get());
            assertEquals(0, map.updateCount());
        }
    }
}
