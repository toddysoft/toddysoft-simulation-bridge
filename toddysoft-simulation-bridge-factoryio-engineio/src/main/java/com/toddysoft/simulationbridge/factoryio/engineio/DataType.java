// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio;

/** The ten data types of Engine I/O points, in shared-memory order. */
public enum DataType {
    BIT(512),
    BYTE(256),
    SHORT(256),
    INT(256),
    LONG(256),
    FLOAT(256),
    DOUBLE(256),
    STRING(256),
    DATE_TIME(256),
    TIME_SPAN(256);

    private final int count;

    DataType(int count) {
        this.count = count;
    }

    /** Number of points of this type in each group. */
    public int count() {
        return count;
    }
}
