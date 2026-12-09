// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class DataTypeTest {

    @Test
    void typesAreInLayoutOrderWithCounts() {
        assertArrayEquals(new DataType[] {
                DataType.BIT, DataType.BYTE, DataType.SHORT, DataType.INT, DataType.LONG,
                DataType.FLOAT, DataType.DOUBLE, DataType.STRING, DataType.DATE_TIME, DataType.TIME_SPAN
        }, DataType.values());
        assertEquals(512, DataType.BIT.count());
        for (DataType type : DataType.values()) {
            if (type != DataType.BIT) {
                assertEquals(256, type.count(), type.name());
            }
        }
    }

    @Test
    void groupsAreInMemoryOrder() {
        assertArrayEquals(new MemoryGroup[] {MemoryGroup.INPUT, MemoryGroup.OUTPUT, MemoryGroup.MEMORY},
                MemoryGroup.values());
    }
}
