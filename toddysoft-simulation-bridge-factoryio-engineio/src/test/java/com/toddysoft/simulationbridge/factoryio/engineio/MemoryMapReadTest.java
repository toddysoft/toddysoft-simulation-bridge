// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio;

import static com.toddysoft.simulationbridge.factoryio.engineio.MemoryGroup.INPUT;
import static com.toddysoft.simulationbridge.factoryio.engineio.MemoryGroup.MEMORY;
import static com.toddysoft.simulationbridge.factoryio.engineio.MemoryGroup.OUTPUT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.toddysoft.simulationbridge.factoryio.engineio.shm.HeapSharedMemory;
import com.toddysoft.simulationbridge.factoryio.engineio.shm.RawMemoryAccess;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class MemoryMapReadTest {

    private HeapSharedMemory sm;
    private RawMemoryAccess raw;
    private MemoryMap map;

    @BeforeEach
    void setUp() {
        sm = new HeapSharedMemory();
        raw = new RawMemoryAccess(sm);
        map = new MemoryMap(sm);
    }

    @AfterEach
    void tearDown() {
        map.close();
    }

    @Test
    void everyTypeIsVisibleAfterUpdate() {
        for (MemoryGroup g : MemoryGroup.values()) {
            raw.writeBit(g, 0, true);
            raw.writeBit(g, 511, true);
            raw.writeByte(g, 1, 200);
            raw.writeShort(g, 255, (short) -7);
            raw.writeInt(g, 0, 42);
            raw.writeLong(g, 1, Long.MIN_VALUE);
            raw.writeFloat(g, 255, 2.5f);
            raw.writeDouble(g, 0, -1.25);
            raw.writeString(g, 1, "Füllstand");
            raw.writeDateTimeTicks(g, 255, 638_655_000_000_000_000L);
            raw.writeTimeSpanTicks(g, 0, -10_000_000L);
            raw.writeName(g, DataType.INT, 0, "Counter " + g);
        }
        map.update();
        for (MemoryGroup g : MemoryGroup.values()) {
            assertTrue(map.bit(g, 0).get());
            assertTrue(map.bit(g, 511).get());
            assertFalse(map.bit(g, 1).get());
            assertEquals(200, map.byteValue(g, 1).get());
            assertEquals((short) -7, map.shortValue(g, 255).get());
            assertEquals(42, map.intValue(g, 0).get());
            assertEquals(Long.MIN_VALUE, map.longValue(g, 1).get());
            assertEquals(2.5f, map.floatValue(g, 255).get());
            assertEquals(-1.25, map.doubleValue(g, 0).get());
            assertEquals("Füllstand", map.string(g, 1).get());
            assertEquals(638_655_000_000_000_000L, map.dateTime(g, 255).ticks());
            assertEquals(LocalDateTime.of(2024, 10, 26, 0, 40), map.dateTime(g, 255).get());
            assertEquals(Duration.ofSeconds(-1), map.timeSpan(g, 0).get());
            assertEquals("Counter " + g, map.intValue(g, 0).name());
            assertTrue(map.intValue(g, 0).hasName());
            assertEquals("", map.intValue(g, 1).name());
        }
    }

    @Test
    void gettersBeforeAnyUpdateReturnDefaults() {
        raw.writeInt(INPUT, 0, 42);
        raw.writeName(INPUT, DataType.INT, 0, "Counter");
        assertEquals(0, map.intValue(INPUT, 0).get());
        assertEquals("", map.intValue(INPUT, 0).name());
        assertEquals("", map.string(INPUT, 0).get());
        assertEquals(LocalDateTime.of(1, 1, 1, 0, 0), map.dateTime(INPUT, 0).get());
        assertEquals(Duration.ZERO, map.timeSpan(INPUT, 0).get());
    }

    @Test
    void gettersAndLookupsNeverReadSharedMemory() {
        raw.writeInt(INPUT, 3, 1);
        raw.writeName(INPUT, DataType.INT, 3, "Old");
        map.update();
        raw.writeInt(INPUT, 3, 2);
        raw.writeName(INPUT, DataType.INT, 3, "New");
        assertEquals(1, map.intValue(INPUT, 3).get());
        assertEquals("Old", map.intValue(INPUT, 3).name());
        assertTrue(map.intValue(INPUT, "Old").isPresent());
        assertTrue(map.intValue(INPUT, "New").isEmpty());
        map.update();
        assertEquals(2, map.intValue(INPUT, 3).get());
        assertTrue(map.intValue(INPUT, "New").isPresent());
    }

    @Test
    void pointsHaveStableIdentityAndMetadata() {
        MemoryInt p = map.intValue(OUTPUT, 7);
        assertSame(p, map.intValue(OUTPUT, 7));
        assertSame(p, map.point(OUTPUT, DataType.INT, 7));
        assertEquals(OUTPUT, p.group());
        assertEquals(DataType.INT, p.type());
        assertEquals(7, p.address());
        assertEquals(0, p.value());
    }

    @Test
    void pointsListIsUnmodifiableAndInAddressOrder() {
        List<MemoryPoint> points = map.points(MEMORY, DataType.BIT);
        assertEquals(512, points.size());
        for (int i = 0; i < points.size(); i++) {
            assertEquals(i, points.get(i).address());
        }
        assertThrows(UnsupportedOperationException.class, () -> points.remove(0));
    }

    @Test
    void addressOutOfRangeThrows() {
        assertThrows(IndexOutOfBoundsException.class, () -> map.bit(INPUT, 512));
        assertThrows(IndexOutOfBoundsException.class, () -> map.intValue(INPUT, 256));
        assertThrows(IndexOutOfBoundsException.class, () -> map.intValue(INPUT, -1));
    }
}
