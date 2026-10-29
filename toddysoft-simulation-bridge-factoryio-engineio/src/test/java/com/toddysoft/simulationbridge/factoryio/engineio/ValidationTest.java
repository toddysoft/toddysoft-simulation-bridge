// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio;

import static com.toddysoft.simulationbridge.factoryio.engineio.MemoryGroup.OUTPUT;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.toddysoft.simulationbridge.factoryio.engineio.shm.HeapSharedMemory;
import java.lang.foreign.ValueLayout;
import java.time.Duration;
import java.time.LocalDateTime;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ValidationTest {

    private HeapSharedMemory sm;
    private MemoryMap map;

    @BeforeEach
    void setUp() {
        sm = new HeapSharedMemory();
        map = new MemoryMap(sm);
    }

    @AfterEach
    void tearDown() {
        map.close();
    }

    @Test
    void invalidValuesAreRejectedAndChangeNothing() {
        byte[] before = sm.segment().toArray(ValueLayout.JAVA_BYTE);
        assertThrows(IllegalArgumentException.class, () -> map.byteValue(OUTPUT, 0).set(-1));
        assertThrows(IllegalArgumentException.class, () -> map.byteValue(OUTPUT, 0).set(256));
        assertThrows(IllegalArgumentException.class, () -> map.string(OUTPUT, 0).set("x".repeat(65)));
        assertThrows(IllegalArgumentException.class, () -> map.string(OUTPUT, 0).set("bad \uD83D"));
        assertThrows(IllegalArgumentException.class, () -> map.bit(OUTPUT, 0).setName("n".repeat(65)));
        assertThrows(IllegalArgumentException.class, () -> map.bit(OUTPUT, 0).setName("\uDE00"));
        assertThrows(IllegalArgumentException.class,
                () -> map.dateTime(OUTPUT, 0).set(LocalDateTime.of(2026, 1, 1, 0, 0, 0, 150)));
        assertThrows(IllegalArgumentException.class, () -> map.dateTime(OUTPUT, 0).set(LocalDateTime.of(0, 1, 1, 0, 0)));
        assertThrows(IllegalArgumentException.class, () -> map.timeSpan(OUTPUT, 0).set(Duration.ofNanos(50)));
        assertEquals(0, map.byteValue(OUTPUT, 0).get());
        assertEquals("", map.string(OUTPUT, 0).get());
        assertEquals("", map.bit(OUTPUT, 0).name());
        map.update();
        assertArrayEquals(before, sm.segment().toArray(ValueLayout.JAVA_BYTE));
    }

    @Test
    void boundariesAreAccepted() {
        map.byteValue(OUTPUT, 0).set(0);
        map.byteValue(OUTPUT, 1).set(255);
        map.string(OUTPUT, 0).set("x".repeat(64));
        map.bit(OUTPUT, 0).setName("n".repeat(64));
        map.dateTime(OUTPUT, 0).set(LocalDateTime.of(9999, 12, 31, 23, 59, 59, 999_999_900));
        map.update();
        assertEquals(255, map.byteValue(OUTPUT, 1).get());
        assertEquals(64, map.string(OUTPUT, 0).get().length());
    }

    @Test
    void nullIsTreatedAsEmpty() {
        map.string(OUTPUT, 0).set("abc");
        map.string(OUTPUT, 0).set(null);
        assertEquals("", map.string(OUTPUT, 0).get());
        map.bit(OUTPUT, 0).setName("abc");
        map.bit(OUTPUT, 0).setName(null);
        assertEquals("", map.bit(OUTPUT, 0).name());
    }

    @Test
    void settersOnClosedMapThrow() {
        MemoryInt p = map.intValue(OUTPUT, 0);
        map.close();
        assertThrows(IllegalStateException.class, () -> p.set(1));
        assertThrows(IllegalStateException.class, () -> p.setName("x"));
    }
}
