// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio;

import com.toddysoft.simulationbridge.factoryio.engineio.internal.StringRecord;
import java.lang.foreign.MemorySegment;

/**
 * A string point holding at most 64 UTF-16 code units. See {@link MemoryPoint} for caching and
 * threading.
 */
public final class MemoryString extends MemoryPoint {

    private volatile String value = "";

    MemoryString(MemoryMap map, MemoryGroup group, int address) {
        super(map, group, DataType.STRING, address);
    }

    /** The cached value; never {@code null}. */
    public String get() {
        map.ensureOpen();
        return value;
    }

    /**
     * Sets the value; written by the next {@link MemoryMap#update()}. {@code null} is treated as
     * {@code ""}.
     *
     * @throws IllegalArgumentException if longer than 64 UTF-16 code units or containing an
     *                                  unpaired surrogate
     */
    public void set(String newValue) {
        String v = StringRecord.validate(newValue);
        map.ensureOpen();
        synchronized (this) {
            if (v.equals(value)) {
                return;
            }
            value = v;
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
        if (StringRecord.matches(snapshot, valueOffset, value)) {
            return null;
        }
        String newValue = StringRecord.decode(snapshot, valueOffset);
        synchronized (this) {
            if (isValueDirtyLocked() || newValue.equals(value)) {
                return null;
            }
            String oldValue = value;
            value = newValue;
            return change(oldValue, newValue);
        }
    }

    @Override
    void encodeValueLocked(MemorySegment shm, long valueOffset) {
        StringRecord.encode(shm, valueOffset, value);
    }

    @Override
    void resetValueLocked() {
        value = "";
    }

    @Override
    Object boxedValue() {
        return value;
    }
}
