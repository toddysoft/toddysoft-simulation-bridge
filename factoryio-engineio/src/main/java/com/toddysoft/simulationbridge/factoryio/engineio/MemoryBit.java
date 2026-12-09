// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio;

import com.toddysoft.simulationbridge.factoryio.engineio.internal.Values;
import java.lang.foreign.MemorySegment;

/** A bit point. See {@link MemoryPoint} for caching and threading. */
public final class MemoryBit extends MemoryPoint {

    private volatile boolean value;

    MemoryBit(MemoryMap map, MemoryGroup group, int address) {
        super(map, group, DataType.BIT, address);
    }

    /** The cached value. */
    public boolean get() {
        map.ensureOpen();
        return value;
    }

    /**
     * Sets the value; written by the next {@link MemoryMap#update()}. Setting a value equal to the
     * cached one does nothing.
     */
    public void set(boolean newValue) {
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
        boolean newValue = Values.getBit(snapshot, valueOffset);
        synchronized (this) {
            if (isValueDirtyLocked() || newValue == value) {
                return null;
            }
            boolean oldValue = value;
            value = newValue;
            return change(oldValue, newValue);
        }
    }

    @Override
    void encodeValueLocked(MemorySegment shm, long valueOffset) {
        Values.setBit(shm, valueOffset, value);
    }

    @Override
    void resetValueLocked() {
        value = false;
    }

    @Override
    Object boxedValue() {
        return value;
    }
}
