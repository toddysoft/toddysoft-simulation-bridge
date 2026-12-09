// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio.internal;

import com.toddysoft.simulationbridge.factoryio.engineio.DataType;
import com.toddysoft.simulationbridge.factoryio.engineio.MemoryGroup;

/** Byte offsets of the Engine I/O shared memory, as documented in docs/LAYOUT.md. */
public final class Layout {

    /** Size of the name header (a string record) in front of every value. */
    public static final int HEADER_SIZE = StringRecord.SIZE;

    private static final int[] VALUE_SIZES = {1, 1, 2, 4, 8, 4, 8, StringRecord.SIZE, 8, 8};
    private static final int[] BLOCK_OFFSETS = new int[DataType.values().length];

    public static final int GROUP_SIZE;
    public static final int TOTAL_SIZE;

    static {
        int offset = 0;
        for (DataType t : DataType.values()) {
            BLOCK_OFFSETS[t.ordinal()] = offset;
            offset += blockSize(t);
        }
        GROUP_SIZE = offset;
        TOTAL_SIZE = GROUP_SIZE * MemoryGroup.values().length;
    }

    private Layout() {
    }

    public static int valueSize(DataType type) {
        return VALUE_SIZES[type.ordinal()];
    }

    public static int elementSize(DataType type) {
        return HEADER_SIZE + VALUE_SIZES[type.ordinal()];
    }

    public static int blockSize(DataType type) {
        return elementSize(type) * type.count();
    }

    public static int blockOffset(MemoryGroup group, DataType type) {
        return group.ordinal() * GROUP_SIZE + BLOCK_OFFSETS[type.ordinal()];
    }

    public static int elementOffset(MemoryGroup group, DataType type, int address) {
        return blockOffset(group, type) + address * elementSize(type);
    }

    public static int valueOffset(MemoryGroup group, DataType type, int address) {
        return elementOffset(group, type, address) + HEADER_SIZE;
    }
}
