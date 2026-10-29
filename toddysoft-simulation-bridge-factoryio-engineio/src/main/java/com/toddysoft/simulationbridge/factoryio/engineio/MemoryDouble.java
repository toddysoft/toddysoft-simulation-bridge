// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio;

import com.toddysoft.simulationbridge.factoryio.engineio.internal.Values;
import java.lang.foreign.MemorySegment;

/** A 64-bit floating point point. Equality follows .NET: NaN equals NaN and 0.0 equals -0.0. See {@link MemoryPoint} for caching and threading. */
public final class MemoryDouble extends MemoryPoint {

    private volatile double value;

    MemoryDouble(MemoryMap map, MemoryGroup group, int address) {
        super(map, group, DataType.DOUBLE, address);
    }

    /** The cached value. */
    public double get() {
        map.ensureOpen();
        return value;
    }

    /**
     * Sets the value; written by the next {@link MemoryMap#update()}. Setting a value equal to the
     * cached one does nothing.
     */
    public void set(double newValue) {
        map.ensureOpen();
        synchronized (this) {
            if (Values.dotNetEquals(newValue, value)) {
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
        double newValue = Values.getDouble(snapshot, valueOffset);
        synchronized (this) {
            if (isValueDirtyLocked() || Values.dotNetEquals(newValue, value)) {
                return null;
            }
            double oldValue = value;
            value = newValue;
            return change(oldValue, newValue);
        }
    }

    @Override
    void encodeValueLocked(MemorySegment shm, long valueOffset) {
        Values.setDouble(shm, valueOffset, value);
    }

    @Override
    void resetValueLocked() {
        value = 0d;
    }

    @Override
    Object boxedValue() {
        return value;
    }
}
