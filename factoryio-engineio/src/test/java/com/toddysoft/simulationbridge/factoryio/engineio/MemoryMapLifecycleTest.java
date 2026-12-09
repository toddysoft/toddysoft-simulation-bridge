// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio;

import static com.toddysoft.simulationbridge.factoryio.engineio.MemoryGroup.INPUT;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.toddysoft.simulationbridge.factoryio.engineio.shm.HeapSharedMemory;
import com.toddysoft.simulationbridge.factoryio.engineio.shm.RawMemoryAccess;
import java.lang.foreign.ValueLayout;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;

class MemoryMapLifecycleTest {

    @Test
    void openingDoesNotModifySharedMemory() {
        try (HeapSharedMemory sm = new HeapSharedMemory()) {
            RawMemoryAccess raw = new RawMemoryAccess(sm);
            raw.writeName(INPUT, DataType.STRING, 9, "keep me");
            raw.writeDouble(MemoryGroup.MEMORY, 3, 1e9);
            byte[] before = sm.segment().toArray(ValueLayout.JAVA_BYTE);
            MemoryMap map = new MemoryMap(sm);
            assertArrayEquals(before, sm.segment().toArray(ValueLayout.JAVA_BYTE));
            map.update();
            assertArrayEquals(before, sm.segment().toArray(ValueLayout.JAVA_BYTE));
        }
    }

    @Test
    void useAfterCloseThrows() {
        MemoryMap map = new MemoryMap(new HeapSharedMemory());
        MemoryBit bit = map.bit(INPUT, 0);
        assertTrue(map.isOpen());
        map.close();
        map.close(); // idempotent
        assertFalse(map.isOpen());
        assertThrows(IllegalStateException.class, map::update);
        assertThrows(IllegalStateException.class, () -> map.bit(INPUT, 0));
        assertThrows(IllegalStateException.class, () -> map.find(INPUT, "x"));
        assertThrows(IllegalStateException.class, bit::get);
        assertThrows(IllegalStateException.class, bit::name);
    }

    @Test
    void closingTheMapClosesTheSharedMemory() {
        HeapSharedMemory sm = new HeapSharedMemory();
        new MemoryMap(sm).close();
        assertThrows(IllegalStateException.class, () -> sm.segment().get(ValueLayout.JAVA_BYTE, 0));
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void openOnNonWindowsIsUnsupported() {
        assertThrows(UnsupportedOperationException.class, MemoryMap::open);
    }

    @Test
    void selectedBlocksOnly() {
        try (HeapSharedMemory sm = new HeapSharedMemory()) {
            RawMemoryAccess raw = new RawMemoryAccess(sm);
            raw.writeBit(INPUT, 1, true);
            BlockId inputBits = new BlockId(INPUT, DataType.BIT);
            MemoryMap map = new MemoryMap(sm, MemoryMapOptions.builder().syncedBlocks(Set.of(inputBits)).build());
            assertEquals(Set.of(inputBits), map.syncedBlocks());
            map.update();
            assertTrue(map.bit(INPUT, 1).get());
            assertThrows(IllegalStateException.class, () -> map.intValue(INPUT, 0));
            assertThrows(IllegalStateException.class, () -> map.bit(MemoryGroup.OUTPUT, 0));
            assertTrue(map.find(INPUT, "x").isEmpty());
            assertThrows(IllegalArgumentException.class,
                    () -> MemoryMapOptions.builder().syncedBlocks(Set.of()).build());
        }
    }
}
