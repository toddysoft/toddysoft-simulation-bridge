// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class BlockIdTest {

    @Test
    void allHasThirtyBlocksInGroupThenTypeOrder() {
        Set<BlockId> all = BlockId.all();
        assertEquals(30, all.size());
        List<BlockId> expected = new ArrayList<>();
        for (MemoryGroup g : MemoryGroup.values()) {
            for (DataType t : DataType.values()) {
                expected.add(new BlockId(g, t));
            }
        }
        assertEquals(expected, new ArrayList<>(all));
        assertThrows(UnsupportedOperationException.class, () -> all.add(new BlockId(MemoryGroup.INPUT, DataType.BIT)));
    }
}
