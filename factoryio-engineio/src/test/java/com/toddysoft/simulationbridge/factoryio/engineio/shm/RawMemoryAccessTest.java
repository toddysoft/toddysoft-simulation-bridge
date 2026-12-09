// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio.shm;

import static com.toddysoft.simulationbridge.factoryio.engineio.testutil.GoldenBlocks.NAMES;
import static com.toddysoft.simulationbridge.factoryio.engineio.testutil.GoldenBlocks.VALUES;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.toddysoft.simulationbridge.factoryio.engineio.DataType;
import com.toddysoft.simulationbridge.factoryio.engineio.MemoryGroup;
import com.toddysoft.simulationbridge.factoryio.engineio.testutil.GoldenBlocks;
import com.toddysoft.simulationbridge.factoryio.engineio.testutil.TestLayout;
import java.lang.foreign.ValueLayout;
import org.junit.jupiter.api.Test;

class RawMemoryAccessTest {

    static void writeGoldenValue(RawMemoryAccess raw, MemoryGroup g, DataType t, int address, Object v) {
        switch (t) {
            case BIT -> raw.writeBit(g, address, (Boolean) v);
            case BYTE -> raw.writeByte(g, address, (Integer) v);
            case SHORT -> raw.writeShort(g, address, (Short) v);
            case INT -> raw.writeInt(g, address, (Integer) v);
            case LONG -> raw.writeLong(g, address, (Long) v);
            case FLOAT -> raw.writeFloat(g, address, (Float) v);
            case DOUBLE -> raw.writeDouble(g, address, (Double) v);
            case STRING -> raw.writeString(g, address, (String) v);
            case DATE_TIME -> raw.writeDateTimeTicks(g, address, (Long) v);
            case TIME_SPAN -> raw.writeTimeSpanTicks(g, address, (Long) v);
        }
    }

    @Test
    void writesEveryTypeExactlyLikeTheOriginal() {
        try (HeapSharedMemory sm = new HeapSharedMemory()) {
            RawMemoryAccess raw = new RawMemoryAccess(sm);
            for (DataType t : DataType.values()) {
                int ti = t.ordinal();
                int[] addresses = GoldenBlocks.addresses(ti);
                for (int slot = 0; slot < 3; slot++) {
                    raw.writeName(MemoryGroup.INPUT, t, addresses[slot], NAMES[slot]);
                    if (!GoldenBlocks.originalSkipsValue(ti, slot)) {
                        writeGoldenValue(raw, MemoryGroup.INPUT, t, addresses[slot], VALUES[ti][slot]);
                    }
                    int offset = TestLayout.element(TestLayout.INPUTS, ti, addresses[slot]);
                    byte[] actual = sm.segment().asSlice(offset, TestLayout.elementSize(ti)).toArray(ValueLayout.JAVA_BYTE);
                    assertArrayEquals(GoldenBlocks.element(ti, slot).bytes(), actual, t + " slot " + slot);
                }
            }
        }
    }

    @Test
    void readsBackWhatItWrote() {
        try (HeapSharedMemory sm = new HeapSharedMemory()) {
            RawMemoryAccess raw = new RawMemoryAccess(sm);
            raw.writeName(MemoryGroup.OUTPUT, DataType.INT, 7, "Counter");
            raw.writeInt(MemoryGroup.OUTPUT, 7, -5);
            raw.writeString(MemoryGroup.MEMORY, 3, "Füllstand");
            raw.writeDateTimeTicks(MemoryGroup.MEMORY, 0, 42L);
            raw.writeByte(MemoryGroup.INPUT, 2, 200);
            assertEquals("Counter", raw.readName(MemoryGroup.OUTPUT, DataType.INT, 7));
            assertEquals(-5, raw.readInt(MemoryGroup.OUTPUT, 7));
            assertEquals("Füllstand", raw.readString(MemoryGroup.MEMORY, 3));
            assertEquals(42L, raw.readDateTimeTicks(MemoryGroup.MEMORY, 0));
            assertEquals(200, raw.readByte(MemoryGroup.INPUT, 2));
        }
    }

    @Test
    void bitReadsAnyNonZeroByteAsTrue() {
        try (HeapSharedMemory sm = new HeapSharedMemory()) {
            RawMemoryAccess raw = new RawMemoryAccess(sm);
            int offset = TestLayout.value(TestLayout.INPUTS, TestLayout.BIT, 5);
            assertFalse(raw.readBit(MemoryGroup.INPUT, 5));
            sm.segment().set(ValueLayout.JAVA_BYTE, offset, (byte) 2);
            assertTrue(raw.readBit(MemoryGroup.INPUT, 5));
            raw.writeBit(MemoryGroup.INPUT, 5, true);
            assertEquals(1, sm.segment().get(ValueLayout.JAVA_BYTE, offset));
        }
    }
}
