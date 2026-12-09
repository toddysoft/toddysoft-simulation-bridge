// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio.testutil;

/**
 * Offsets recomputed independently from the layout table in docs/LAYOUT.md, so tests never rely on
 * the library's own layout constants. Types and groups are given as indexes in layout order.
 */
public final class TestLayout {

    public static final int HEADER = 137;
    public static final int[] COUNTS = {512, 256, 256, 256, 256, 256, 256, 256, 256, 256};
    public static final int[] VALUE_SIZES = {1, 1, 2, 4, 8, 4, 8, 137, 8, 8};
    public static final int GROUP_SIZE = 432_384;
    public static final int TOTAL = 1_297_152;

    // type indexes
    public static final int BIT = 0, BYTE = 1, SHORT = 2, INT = 3, LONG = 4, FLOAT = 5, DOUBLE = 6,
            STRING = 7, DATE_TIME = 8, TIME_SPAN = 9;
    // group indexes (memory order)
    public static final int INPUTS = 0, OUTPUTS = 1, MEMORIES = 2;

    private TestLayout() {
    }

    public static int elementSize(int type) {
        return HEADER + VALUE_SIZES[type];
    }

    public static int blockOffsetInGroup(int type) {
        int offset = 0;
        for (int t = 0; t < type; t++) {
            offset += COUNTS[t] * elementSize(t);
        }
        return offset;
    }

    public static int blockOffset(int group, int type) {
        return group * GROUP_SIZE + blockOffsetInGroup(type);
    }

    public static int element(int group, int type, int address) {
        return blockOffset(group, type) + address * elementSize(type);
    }

    public static int value(int group, int type, int address) {
        return element(group, type, address) + HEADER;
    }
}
