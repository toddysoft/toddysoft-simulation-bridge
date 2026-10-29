// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio;

import com.toddysoft.simulationbridge.factoryio.engineio.internal.Values;
import java.lang.foreign.MemorySegment;

/** An unsigned byte point; values are 0&ndash;255. See {@link MemoryPoint} for caching and threading. */
public final class MemoryByte extends MemoryPoint {

    private volatile int value;

    MemoryByte(MemoryMap map, MemoryGroup group, int address) {
        super(map, group, DataType.BYTE, address);
    }

    /** The cached value. */
    public int get() {
        map.ensureOpen();
        return value;
    }

    /**
     * Sets the value; written by the next {@link MemoryMap#update()}. Setting a value equal to the
     * cached one does nothing.
     */
    public void set(int newValue) {
        if (newValue < 0 || newValue > 255) {
            throw new IllegalArgumentException("byte value must be 0-255: " + newValue);
        }
        map.ensureOpen();
        synchronized (this) {
            if (newValue == value) {
                return;
            }
            value = newValue;
            valueSetLocked();
        }
        map.markDirty(this);
    }

    @Override
    public Object value() {
        return get();
    }

    @Override
    ValueChange applyValue(MemorySegment snapshot, long valueOffset) {
        int newValue = Values.getByte(snapshot, valueOffset);
        synchronized (this) {
            if (isValueDirtyLocked() || newValue == value) {
                return null;
            }
            int oldValue = value;
            value = newValue;
            return change(oldValue, newValue);
        }
    }

    @Override
    void encodeValueLocked(MemorySegment shm, long valueOffset) {
        Values.setByte(shm, valueOffset, value);
    }

    @Override
    void resetValueLocked() {
        value = 0;
    }

    @Override
    Object boxedValue() {
        return value;
    }
}
