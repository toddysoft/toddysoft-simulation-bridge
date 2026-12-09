// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio;

import static com.toddysoft.simulationbridge.factoryio.engineio.MemoryGroup.INPUT;
import static com.toddysoft.simulationbridge.factoryio.engineio.testutil.GoldenBlocks.NAMES;
import static com.toddysoft.simulationbridge.factoryio.engineio.testutil.GoldenBlocks.VALUES;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.toddysoft.simulationbridge.factoryio.engineio.shm.HeapSharedMemory;
import com.toddysoft.simulationbridge.factoryio.engineio.shm.RawMemoryAccess;
import com.toddysoft.simulationbridge.factoryio.engineio.testutil.GoldenBlocks;
import com.toddysoft.simulationbridge.factoryio.engineio.testutil.PointValues;
import com.toddysoft.simulationbridge.factoryio.engineio.testutil.TestLayout;
import java.lang.foreign.ValueLayout;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ClearTest {

    @Test
    void clearProducesTheOriginalsBytesAndLeavesUnsyncedBlocksAlone() {
        Set<BlockId> inputs = new HashSet<>();
        for (DataType t : DataType.values()) {
            inputs.add(new BlockId(INPUT, t));
        }
        try (HeapSharedMemory sm = new HeapSharedMemory();
             MemoryMap map = new MemoryMap(sm, MemoryMapOptions.builder().syncedBlocks(inputs).build())) {
            RawMemoryAccess raw = new RawMemoryAccess(sm);
            raw.writeName(MemoryGroup.OUTPUT, DataType.INT, 3, "untouched");
            for (DataType t : DataType.values()) {
                int ti = t.ordinal();
                int[] addresses = GoldenBlocks.addresses(ti);
                for (int slot = 0; slot < 3; slot++) {
                    MemoryPoint p = map.point(INPUT, t, addresses[slot]);
                    p.setName(NAMES[slot]);
                    PointValues.set(p, VALUES[ti][slot]);
                }
            }
            map.update();
            map.clear();
            byte[] after = sm.segment().toArray(ValueLayout.JAVA_BYTE);
            for (DataType t : DataType.values()) {
                int ti = t.ordinal();
                int[] addresses = GoldenBlocks.addresses(ti);
                for (int slot = 0; slot < 3; slot++) {
                    int element = TestLayout.element(TestLayout.INPUTS, ti, addresses[slot]);
                    byte[] actual = new byte[TestLayout.elementSize(ti)];
                    System.arraycopy(after, element, actual, 0, actual.length);
                    assertArrayEquals(GoldenBlocks.cleared(ti, slot).bytes(), actual, t + " slot " + slot);
                }
            }
            assertEquals("untouched", raw.readName(MemoryGroup.OUTPUT, DataType.INT, 3));
            assertEquals("", map.intValue(INPUT, 0).name());
            assertEquals(0, map.intValue(INPUT, 0).get());
            assertTrue(map.intValue(INPUT, "Sensor 0").isEmpty());

            // after a clear, new shared-memory content is picked up normally
            raw.writeInt(INPUT, 0, 5);
            map.update();
            assertEquals(5, map.intValue(INPUT, 0).get());
        }
    }
}
