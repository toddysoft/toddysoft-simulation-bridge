// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.toddysoft.simulationbridge.factoryio.engineio.DataType;
import com.toddysoft.simulationbridge.factoryio.engineio.MemoryGroup;
import com.toddysoft.simulationbridge.factoryio.engineio.testutil.TestLayout;
import org.junit.jupiter.api.Test;

class LayoutTest {

    @Test
    void knownOffsets() {
        assertEquals(0, Layout.elementOffset(MemoryGroup.INPUT, DataType.BIT, 0));
        assertEquals(432_384, Layout.elementOffset(MemoryGroup.OUTPUT, DataType.BIT, 0));
        assertEquals(1_297_152 - 145, Layout.elementOffset(MemoryGroup.MEMORY, DataType.TIME_SPAN, 255));
        assertEquals(214_784 + 141, Layout.elementOffset(MemoryGroup.INPUT, DataType.FLOAT, 1));
        assertEquals(1_297_152, Layout.TOTAL_SIZE);
        assertEquals(70_144, Layout.blockSize(DataType.STRING));
        assertEquals(432_384, Layout.GROUP_SIZE);
    }

    @Test
    void everyElementMatchesIndependentComputation() {
        for (MemoryGroup g : MemoryGroup.values()) {
            for (DataType t : DataType.values()) {
                int gi = g.ordinal();
                int ti = t.ordinal();
                assertEquals(TestLayout.blockOffset(gi, ti), Layout.blockOffset(g, t), g + " " + t);
                assertEquals(TestLayout.elementSize(ti), Layout.elementSize(t));
                for (int a : new int[] {0, 1, t.count() - 1}) {
                    assertEquals(TestLayout.element(gi, ti, a), Layout.elementOffset(g, t, a));
                    assertEquals(TestLayout.value(gi, ti, a), Layout.valueOffset(g, t, a));
                }
            }
        }
    }
}
