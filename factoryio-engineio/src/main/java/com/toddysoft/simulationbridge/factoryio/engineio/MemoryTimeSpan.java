// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio;

import com.toddysoft.simulationbridge.factoryio.engineio.internal.DotNetTicks;
import com.toddysoft.simulationbridge.factoryio.engineio.internal.Values;
import java.lang.foreign.MemorySegment;
import java.time.Duration;

/** A .NET TimeSpan point, stored as signed 100 ns ticks. See {@link MemoryPoint} for caching and threading. */
public final class MemoryTimeSpan extends MemoryPoint {

    private volatile long ticks;

    MemoryTimeSpan(MemoryMap map, MemoryGroup group, int address) {
        super(map, group, DataType.TIME_SPAN, address);
    }

    /** The cached value. */
    public Duration get() {
        map.ensureOpen();
        return DotNetTicks.toDuration(ticks);
    }

    /** The cached value as raw .NET ticks (100 ns units). */
    public long ticks() {
        map.ensureOpen();
        return ticks;
    }

    /**
     * Sets the value; written by the next {@link MemoryMap#update()}.
     *
     * @throws IllegalArgumentException if not a whole multiple of 100 ns or too large for .NET ticks
     */
    public void set(Duration newValue) {
        setTicks(DotNetTicks.fromDuration(newValue));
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
        return DotNetTicks.toDuration(t);
    }
}
