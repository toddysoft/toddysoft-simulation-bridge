// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio;

import static com.toddysoft.simulationbridge.factoryio.engineio.MemoryGroup.INPUT;
import static com.toddysoft.simulationbridge.factoryio.engineio.MemoryGroup.OUTPUT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.toddysoft.simulationbridge.factoryio.engineio.shm.HeapSharedMemory;
import com.toddysoft.simulationbridge.factoryio.engineio.shm.RawMemoryAccess;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class NameLookupTest {

    private MemoryMap map;
    private RawMemoryAccess raw;

    @BeforeEach
    void setUp() {
        HeapSharedMemory sm = new HeapSharedMemory();
        raw = new RawMemoryAccess(sm);
        map = new MemoryMap(sm);
    }

    @AfterEach
    void tearDown() {
        map.close();
    }

    @Test
    void typedLookupFindsNamedPoint() {
        raw.writeName(INPUT, DataType.BIT, 0, "Diffuse Sensor 1");
        map.update();
        assertSame(map.bit(INPUT, 0), map.bit(INPUT, "Diffuse Sensor 1").orElseThrow());
        assertTrue(map.bit(OUTPUT, "Diffuse Sensor 1").isEmpty());
        assertTrue(map.intValue(INPUT, "Diffuse Sensor 1").isEmpty());
    }

    @Test
    void unknownNameIsEmpty() {
        map.update();
        assertTrue(map.bit(INPUT, "nope").isEmpty());
        assertTrue(map.find(INPUT, "nope").isEmpty());
    }

    @Test
    void findSearchesAllTypesInTypeOrder() {
        raw.writeName(INPUT, DataType.FLOAT, 4, "Level");
        raw.writeName(INPUT, DataType.STRING, 2, "Level");
        raw.writeName(INPUT, DataType.TIME_SPAN, 9, "Elapsed");
        map.update();
        assertSame(map.floatValue(INPUT, 4), map.find(INPUT, "Level").orElseThrow());
        assertSame(map.timeSpan(INPUT, 9), map.find(INPUT, "Elapsed").orElseThrow());
    }

    @Test
    void duplicateNameResolvesToLowestAddress() {
        raw.writeName(OUTPUT, DataType.INT, 7, "Dup");
        raw.writeName(OUTPUT, DataType.INT, 3, "Dup");
        map.update();
        assertEquals(3, map.intValue(OUTPUT, "Dup").orElseThrow().address());
        raw.writeName(OUTPUT, DataType.INT, 3, "");
        map.update();
        assertEquals(7, map.intValue(OUTPUT, "Dup").orElseThrow().address());
    }

    @Test
    void renameIsReflectedAfterNextUpdate() {
        raw.writeName(INPUT, DataType.BIT, 5, "Before");
        map.update();
        raw.writeName(INPUT, DataType.BIT, 5, "After");
        map.update();
        assertTrue(map.bit(INPUT, "Before").isEmpty());
        assertEquals(5, map.bit(INPUT, "After").orElseThrow().address());
    }
}
