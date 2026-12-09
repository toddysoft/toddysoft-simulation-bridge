// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio;

import static com.toddysoft.simulationbridge.factoryio.engineio.MemoryGroup.INPUT;
import static com.toddysoft.simulationbridge.factoryio.engineio.MemoryGroup.MEMORY;
import static com.toddysoft.simulationbridge.factoryio.engineio.MemoryGroup.OUTPUT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.toddysoft.simulationbridge.factoryio.engineio.shm.HeapSharedMemory;
import com.toddysoft.simulationbridge.factoryio.engineio.shm.RawMemoryAccess;
import com.toddysoft.simulationbridge.factoryio.engineio.testutil.TestLayout;
import java.lang.foreign.ValueLayout;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ChangeEventsTest {

    private HeapSharedMemory sm;
    private RawMemoryAccess raw;
    private MemoryMap map;
    private final List<MemoryChanges> events = new ArrayList<>();

    @BeforeEach
    void setUp() {
        sm = new HeapSharedMemory();
        raw = new RawMemoryAccess(sm);
        map = new MemoryMap(sm);
        for (MemoryGroup g : MemoryGroup.values()) {
            map.addListener(g, events::add);
        }
        map.update();
        events.clear();
    }

    @AfterEach
    void tearDown() {
        map.close();
    }

    @Test
    void nameCreatedRenamedCleared() {
        raw.writeName(INPUT, DataType.BIT, 3, "Sensor");
        map.update();
        assertEquals(List.of(new NameChange(INPUT, DataType.BIT, 3, "", "Sensor")), single(INPUT).names());
        raw.writeName(INPUT, DataType.BIT, 3, "Sensor 2");
        map.update();
        assertEquals(List.of(new NameChange(INPUT, DataType.BIT, 3, "Sensor", "Sensor 2")), single(INPUT).names());
        raw.writeName(INPUT, DataType.BIT, 3, "");
        map.update();
        assertEquals(List.of(new NameChange(INPUT, DataType.BIT, 3, "Sensor 2", "")), single(INPUT).names());
    }

    @Test
    void valueChangesForEveryType() {
        raw.writeBit(OUTPUT, 1, true);
        raw.writeByte(OUTPUT, 1, 7);
        raw.writeShort(OUTPUT, 1, (short) -2);
        raw.writeInt(OUTPUT, 1, 3);
        raw.writeLong(OUTPUT, 1, 4L);
        raw.writeFloat(OUTPUT, 1, 0.5f);
        raw.writeDouble(OUTPUT, 1, 0.25);
        raw.writeString(OUTPUT, 1, "s");
        raw.writeDateTimeTicks(OUTPUT, 1, 10_000_000L);
        raw.writeTimeSpanTicks(OUTPUT, 1, 20_000_000L);
        map.update();
        List<ValueChange> values = single(OUTPUT).values();
        List<Object> newValues = new ArrayList<>();
        List<Object> oldValues = new ArrayList<>();
        for (ValueChange c : values) {
            assertEquals(1, c.address());
            newValues.add(c.newValue());
            oldValues.add(c.oldValue());
        }
        assertEquals(List.of(true, 7, (short) -2, 3, 4L, 0.5f, 0.25, "s",
                LocalDateTime.of(1, 1, 1, 0, 0, 1), Duration.ofSeconds(2)), newValues);
        assertEquals(List.of(false, 0, (short) 0, 0, 0L, 0f, 0d, "",
                LocalDateTime.of(1, 1, 1, 0, 0), Duration.ZERO), oldValues);
        assertEquals(DataType.TIME_SPAN, values.get(9).type());
        assertTrue(values.get(0).newValueAsBoolean());
        assertEquals(7, values.get(1).newValueAsInt());
    }

    @Test
    void groupsInOrderAndOnlyWithChanges() {
        raw.writeInt(MEMORY, 0, 1);
        raw.writeInt(INPUT, 0, 1);
        map.update();
        assertEquals(2, events.size());
        assertEquals(INPUT, events.get(0).group());
        assertEquals(MEMORY, events.get(1).group());
    }

    @Test
    void changesAreOrderedByTypeThenAddress() {
        raw.writeName(INPUT, DataType.FLOAT, 2, "f2");
        raw.writeName(INPUT, DataType.BIT, 9, "b9");
        raw.writeName(INPUT, DataType.BIT, 1, "b1");
        raw.writeFloat(INPUT, 7, 1f);
        raw.writeBit(INPUT, 300, true);
        raw.writeBit(INPUT, 4, true);
        map.update();
        MemoryChanges c = single(INPUT);
        assertEquals(List.of("b1", "b9", "f2"), c.names().stream().map(NameChange::newName).toList());
        assertEquals(List.of(4, 300, 7), c.values().stream().map(ValueChange::address).toList());
    }

    @Test
    void firstUpdateReportsInitialState() {
        try (HeapSharedMemory sm2 = new HeapSharedMemory()) {
            RawMemoryAccess raw2 = new RawMemoryAccess(sm2);
            raw2.writeName(INPUT, DataType.BIT, 0, "Diffuse Sensor 1");
            raw2.writeBit(INPUT, 0, true);
            raw2.writeInt(OUTPUT, 5, 9);
            MemoryMap map2 = new MemoryMap(sm2);
            List<MemoryChanges> got = new ArrayList<>();
            map2.addListener(INPUT, got::add);
            map2.addListener(OUTPUT, got::add);
            map2.update();
            assertEquals(2, got.size());
            assertEquals(1, got.get(0).names().size());
            assertEquals(1, got.get(0).values().size());
            assertEquals("Diffuse Sensor 1", got.get(0).values().get(0).name());
            assertEquals(9, got.get(1).values().get(0).newValue());
            got.clear();
            map2.update();
            assertTrue(got.isEmpty());
        }
    }

    @Test
    void sameValueDifferentBytesProduceNoEvent() {
        raw.writeBit(INPUT, 0, true);
        raw.writeFloat(INPUT, 0, 0.0f);
        map.update();
        events.clear();
        // bit stored as 2 is still "true"; -0.0f equals 0.0f by .NET equality
        sm.segment().set(ValueLayout.JAVA_BYTE, TestLayout.value(TestLayout.INPUTS, TestLayout.BIT, 0), (byte) 2);
        raw.writeFloat(INPUT, 0, -0.0f);
        map.update();
        assertTrue(events.isEmpty(), events.toString());
        assertTrue(map.bit(INPUT, 0).get());
    }

    @Test
    void eventsAreImmutableSnapshots() {
        raw.writeInt(INPUT, 0, 1);
        map.update();
        MemoryChanges first = single(INPUT);
        assertThrows(UnsupportedOperationException.class, () -> first.values().add(null));
        assertThrows(UnsupportedOperationException.class, () -> first.names().clear());
        raw.writeInt(INPUT, 0, 2);
        map.update();
        assertEquals(1, first.values().get(0).newValue());
        assertEquals(2, single(INPUT).values().get(0).newValue());
    }

    private MemoryChanges single(MemoryGroup group) {
        assertEquals(1, events.size(), events.toString());
        MemoryChanges c = events.remove(0);
        assertEquals(group, c.group());
        return c;
    }
}
