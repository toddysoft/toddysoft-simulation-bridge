// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio;

import com.toddysoft.simulationbridge.factoryio.engineio.internal.DotNetTicks;
import com.toddysoft.simulationbridge.factoryio.engineio.internal.Values;
import java.lang.foreign.MemorySegment;
import java.time.LocalDateTime;

/** A .NET DateTime point (no time zone), stored as 100 ns ticks since 0001-01-01. See {@link MemoryPoint} for caching and threading. */
public final class MemoryDateTime extends MemoryPoint {

    private volatile long ticks;

    MemoryDateTime(MemoryMap map, MemoryGroup group, int address) {
        super(map, group, DataType.DATE_TIME, address);
    }

    /** The cached value. */
    public LocalDateTime get() {
        map.ensureOpen();
        long t = ticks;
        try {
            return DotNetTicks.toLocalDateTime(t);
        } catch (IllegalArgumentException e) {
            throw new MemoryMapException("stored DateTime ticks out of range: " + t, e);
        }
    }

    /** The cached value as raw .NET ticks (100 ns units). */
    public long ticks() {
        map.ensureOpen();
        return ticks;
    }

    /**
     * Sets the value; written by the next {@link MemoryMap#update()}.
     *
     * @throws IllegalArgumentException if outside the .NET DateTime range or not a whole multiple of 100 ns
     */
    public void set(LocalDateTime newValue) {
        setTicks(DotNetTicks.fromLocalDateTime(newValue));
    }

    /** Sets the raw .NET ticks; written by the next {@link MemoryMap#update()}. */
    public void setTicks(long newTicks) {
        map.ensureOpen();
        synchronized (this) {
            if (newTicks == ticks) {
                return;
            }
            ticks = newTicks;
            valueSetLocked();
        }
        map.markDirty(this);
    }

    @Override
    public Object value() {
        map.ensureOpen();
        return box(ticks);
    }

    @Override
    ValueChange applyValue(MemorySegment snapshot, long valueOffset) {
        long newTicks = Values.getLong(snapshot, valueOffset);
        synchronized (this) {
            if (isValueDirtyLocked() || newTicks == ticks) {
                return null;
            }
            long oldTicks = ticks;
            ticks = newTicks;
            return change(box(oldTicks), box(newTicks));
        }
    }

    @Override
    void encodeValueLocked(MemorySegment shm, long valueOffset) {
        Values.setLong(shm, valueOffset, ticks);
    }

    @Override
    void resetValueLocked() {
        ticks = 0;
    }

    @Override
    Object boxedValue() {
        return box(ticks);
    }

    private static Object box(long t) {
        return t >= 0 && t <= DotNetTicks.MAX_DATE_TIME_TICKS ? DotNetTicks.toLocalDateTime(t) : (Object) t;
    }
}
