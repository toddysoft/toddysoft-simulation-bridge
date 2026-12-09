// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio;

import static com.toddysoft.simulationbridge.factoryio.engineio.MemoryGroup.INPUT;
import static com.toddysoft.simulationbridge.factoryio.engineio.MemoryGroup.OUTPUT;
import static com.toddysoft.simulationbridge.factoryio.engineio.testutil.GoldenBlocks.NAMES;
import static com.toddysoft.simulationbridge.factoryio.engineio.testutil.GoldenBlocks.VALUES;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.toddysoft.simulationbridge.factoryio.engineio.shm.HeapSharedMemory;
import com.toddysoft.simulationbridge.factoryio.engineio.testutil.GoldenBlocks;
import com.toddysoft.simulationbridge.factoryio.engineio.testutil.PointValues;
import com.toddysoft.simulationbridge.factoryio.engineio.testutil.TestLayout;
import java.lang.foreign.ValueLayout;
import java.time.Duration;
import java.time.LocalDateTime;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class MemoryMapWriteTest {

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

    private byte[] bytes() {
        return sm.segment().toArray(ValueLayout.JAVA_BYTE);
    }

    @Test
    void writesEveryTypeExactlyLikeTheOriginalAndNothingElse() {
        byte[] before = bytes();
        boolean[] touched = new boolean[TestLayout.TOTAL];
        for (DataType t : DataType.values()) {
            int ti = t.ordinal();
            int[] addresses = GoldenBlocks.addresses(ti);
            for (int slot = 0; slot < 3; slot++) {
                MemoryPoint p = map.point(INPUT, t, addresses[slot]);
                p.setName(NAMES[slot]);
                // includes -0.0f over 0.0f, which is "equal" and therefore not written (as in the original)
                PointValues.set(p, VALUES[ti][slot]);
                int element = TestLayout.element(TestLayout.INPUTS, ti, addresses[slot]);
                for (int i = 0; i < TestLayout.elementSize(ti); i++) {
                    touched[element + i] = true;
                }
            }
        }
        map.update();
        byte[] after = bytes();
        for (DataType t : DataType.values()) {
            int ti = t.ordinal();
            int[] addresses = GoldenBlocks.addresses(ti);
            for (int slot = 0; slot < 3; slot++) {
                int element = TestLayout.element(TestLayout.INPUTS, ti, addresses[slot]);
                byte[] actual = new byte[TestLayout.elementSize(ti)];
                System.arraycopy(after, element, actual, 0, actual.length);
                assertArrayEquals(GoldenBlocks.element(ti, slot).bytes(), actual, t + " slot " + slot);
            }
        }
        for (int i = 0; i < after.length; i++) {
            if (!touched[i] && after[i] != before[i]) {
                throw new AssertionError("byte " + i + " outside the written elements changed");
            }
        }
    }

    @Test
    void gettersSeeLocalValuesBeforeUpdate() {
        map.intValue(OUTPUT, 4).set(99);
        map.string(OUTPUT, 4).set("hi");
        map.dateTime(OUTPUT, 4).set(LocalDateTime.of(2026, 1, 2, 3, 4, 5));
        map.timeSpan(OUTPUT, 4).set(Duration.ofMillis(1500));
        map.bit(OUTPUT, 4).setName("Motor");
        assertEquals(99, map.intValue(OUTPUT, 4).get());
        assertEquals("hi", map.string(OUTPUT, 4).get());
        assertEquals(LocalDateTime.of(2026, 1, 2, 3, 4, 5), map.dateTime(OUTPUT, 4).get());
        assertEquals(Duration.ofMillis(1500), map.timeSpan(OUTPUT, 4).get());
        assertEquals("Motor", map.bit(OUTPUT, 4).name());
    }

    @Test
    void settersNeverWriteSharedMemory() {
        byte[] before = bytes();
        map.intValue(OUTPUT, 4).set(99);
        map.bit(OUTPUT, 4).setName("Motor");
        map.string(OUTPUT, 0).set("x");
        assertArrayEquals(before, bytes());
        map.update();
        assertEquals(99, sm.segment().get(ValueLayout.JAVA_INT_UNALIGNED.withOrder(java.nio.ByteOrder.LITTLE_ENDIAN),
                TestLayout.value(TestLayout.OUTPUTS, TestLayout.INT, 4)));
    }

    @Test
    void settingAnEqualValueWritesNothing() {
        MemoryFloat f = map.floatValue(OUTPUT, 0);
        MemoryDouble d = map.doubleValue(OUTPUT, 0);
        byte[] before = bytes();
        f.set(-0.0f);           // equal to 0.0f by .NET equality
        d.set(-0.0);
        map.intValue(OUTPUT, 0).set(0);
        map.bit(OUTPUT, 0).set(false);
        map.string(OUTPUT, 0).set("");
        map.bit(OUTPUT, 0).setName("");
        map.update();
        assertArrayEquals(before, bytes());
        assertEquals(0, Float.floatToRawIntBits(f.get()));

        f.set(GoldenBlocks.DOTNET_FLOAT_NAN);
        map.update();
        int offset = TestLayout.value(TestLayout.OUTPUTS, TestLayout.FLOAT, 0);
        int written = sm.segment().get(ValueLayout.JAVA_INT_UNALIGNED.withOrder(java.nio.ByteOrder.LITTLE_ENDIAN), offset);
        assertEquals(0xFFC00000, written);
        f.set(Float.NaN);       // a different NaN payload is still "equal": nothing written
        map.update();
        assertEquals(0xFFC00000, sm.segment().get(ValueLayout.JAVA_INT_UNALIGNED.withOrder(java.nio.ByteOrder.LITTLE_ENDIAN), offset));
        assertTrue(Float.isNaN(f.get()));
    }
}
