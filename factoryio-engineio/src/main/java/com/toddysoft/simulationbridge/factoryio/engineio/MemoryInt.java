// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio;

import com.toddysoft.simulationbridge.factoryio.engineio.internal.Values;
import java.lang.foreign.MemorySegment;

/** A 32-bit signed integer point. See {@link MemoryPoint} for caching and threading. */
public final class MemoryInt extends MemoryPoint {

    private volatile int value;

    MemoryInt(MemoryMap map, MemoryGroup group, int address) {
        super(map, group, DataType.INT, address);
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
        int newValue = Values.getInt(snapshot, valueOffset);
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
        Values.setInt(shm, valueOffset, value);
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
