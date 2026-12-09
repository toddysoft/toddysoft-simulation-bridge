// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio;

import com.toddysoft.simulationbridge.factoryio.engineio.internal.StringRecord;
import java.lang.foreign.MemorySegment;

/**
 * One Engine I/O point: a (group, type, address) with a name and a typed value.
 *
 * <p>A point holds a <em>cached</em> copy of its name and value. Getters return the cache, setters
 * change the cache and mark the point for writing; neither touches shared memory. Only
 * {@link MemoryMap#update()} synchronizes the cache with shared memory. A value you set is visible
 * to getters immediately and written by the next update (it wins over a concurrent change in
 * shared memory).
 *
 * <p><b>Threading:</b> all getters and setters are thread-safe and may be called from any
 * thread, concurrently with {@link MemoryMap#update()}. A set racing an update is written either
 * by that update or by the next one; no write is lost.
 *
 * <p>There is exactly one instance per (group, type, address) per {@link MemoryMap}. Any access
 * after the map is closed throws {@link IllegalStateException}.
 */
public abstract sealed class MemoryPoint permits MemoryBit, MemoryByte, MemoryShort, MemoryInt, MemoryLong,
        MemoryFloat, MemoryDouble, MemoryString, MemoryDateTime, MemoryTimeSpan {

    static final int NAME_DIRTY = 1;
    static final int VALUE_DIRTY = 2;

    final MemoryMap map;
    private final MemoryGroup group;
    private final DataType type;
    private final int address;
    private volatile String name = "";
    /** Pending local writes (NAME_DIRTY, VALUE_DIRTY); guarded by {@code this}. */
    private int dirty;

    MemoryPoint(MemoryMap map, MemoryGroup group, DataType type, int address) {
        this.map = map;
        this.group = group;
        this.type = type;
        this.address = address;
    }

    public final MemoryGroup group() {
        return group;
    }

    public final DataType type() {
        return type;
    }

    public final int address() {
        return address;
    }

    /** The name as of the last update or local set; never {@code null}, {@code ""} if unnamed. */
    public final String name() {
        map.ensureOpen();
        return name;
    }

    public final boolean hasName() {
        return !name().isEmpty();
    }

    /**
     * Sets the name (written by the next update). {@code null} is treated as {@code ""}.
     *
     * @throws IllegalArgumentException if longer than 64 UTF-16 code units or containing an
     *                                  unpaired surrogate
     */
    public final void setName(String newName) {
        String value = StringRecord.validate(newName);
        map.ensureOpen();
        synchronized (this) {
            if (value.equals(name)) {
                return;
            }
            name = value;
            dirty |= NAME_DIRTY;
        }
        map.markDirty(this);
    }

    /** The cached value, boxed. */
    public abstract Object value();

    @Override
    public String toString() {
        return getClass().getSimpleName() + "[" + group + " " + address + " '" + name + "' = " + boxedValue() + "]";
    }

    // ---- hooks for MemoryMap / BlockSync -------------------------------------------------------

    /** Records a local value change; call with the new value already stored, under {@code this}. */
    final void valueSetLocked() {
        dirty |= VALUE_DIRTY;
    }

    final boolean isValueDirtyLocked() {
        return (dirty & VALUE_DIRTY) != 0;
    }

    /** Name without the open check, for internal use. */
    final String nameUnchecked() {
        return name;
    }

    /**
     * Writes pending local changes into shared memory and clears them.
     *
     * @return the dirty bits that were written
     */
    final synchronized int writeDirty(MemorySegment shm, long elementOffset) {
        int written = dirty;
        dirty = 0;
        if ((written & NAME_DIRTY) != 0) {
            StringRecord.encode(shm, elementOffset, name);
        }
        if ((written & VALUE_DIRTY) != 0) {
            encodeValueLocked(shm, elementOffset + StringRecord.SIZE);
        }
        return written;
    }

    /** Applies the name found in a snapshot unless a local name change is pending. */
    final NameChange applyName(MemorySegment snapshot, long elementOffset) {
        if (StringRecord.matches(snapshot, elementOffset, name)) {
            return null;
        }
        String newName = StringRecord.decode(snapshot, elementOffset);
        synchronized (this) {
            if ((dirty & NAME_DIRTY) != 0 || newName.equals(name)) {
                return null;
            }
            String oldName = name;
            name = newName;
            return new NameChange(group, type, address, oldName, newName);
        }
    }

    /** Resets name and value to empty/zero and discards pending changes (after a clear). */
    final synchronized void resetLocked() {
        name = "";
        dirty = 0;
        resetValueLocked();
    }

    final ValueChange change(Object oldValue, Object newValue) {
        return new ValueChange(group, type, address, name, oldValue, newValue);
    }

    /**
     * Applies the value found in a snapshot unless a local value change is pending.
     *
     * @return the change, or {@code null} if the value is equal (by .NET equality) or dirty
     */
    abstract ValueChange applyValue(MemorySegment snapshot, long valueOffset);

    /** Encodes the cached value; called under {@code this}. */
    abstract void encodeValueLocked(MemorySegment shm, long valueOffset);

    /** Resets the cached value to its default; called under {@code this}. */
    abstract void resetValueLocked();

    /** The cached value, boxed, without the open check. */
    abstract Object boxedValue();
}
