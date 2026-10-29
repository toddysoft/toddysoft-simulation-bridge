// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio;

import com.toddysoft.simulationbridge.factoryio.engineio.internal.DirtySet;
import com.toddysoft.simulationbridge.factoryio.engineio.internal.Layout;
import com.toddysoft.simulationbridge.factoryio.engineio.internal.StringRecord;
import java.lang.foreign.MemorySegment;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntConsumer;

/** Synchronization state of one synced block: its points, dirty set, name index and offsets. */
final class BlockSync {

    final BlockId id;
    final MemoryPoint[] points;
    final List<MemoryPoint> pointList;
    final DirtySet dirty;

    private final int shmOffset;
    private final int bufferOffset;
    private final int elementSize;
    private final int size;
    private final MemorySegment shm;
    private final IntConsumer dirtyWriter;
    private volatile Map<String, Integer> nameIndex = Map.of();
    private boolean namesChanged;

    BlockSync(BlockId id, MemoryPoint[] points, MemorySegment shm, int bufferOffset) {
        this.id = id;
        this.points = points;
        this.pointList = Collections.unmodifiableList(Arrays.asList(points));
        this.dirty = new DirtySet(points.length);
        this.shmOffset = Layout.blockOffset(id.group(), id.type());
        this.bufferOffset = bufferOffset;
        this.elementSize = Layout.elementSize(id.type());
        this.size = Layout.blockSize(id.type());
        this.shm = shm;
        this.dirtyWriter = address -> {
            int written = points[address].writeDirty(shm, shmOffset + (long) address * elementSize);
            if ((written & MemoryPoint.NAME_DIRTY) != 0) {
                namesChanged = true;
            }
        };
    }

    int size() {
        return size;
    }

    /** Locked phase: writes pending local changes into shared memory. */
    void writeDirty() {
        dirty.drain(dirtyWriter);
    }

    /** Locked phase: copies the block from shared memory into the snapshot buffer. */
    void copyTo(MemorySegment snapshot) {
        MemorySegment.copy(shm, shmOffset, snapshot, bufferOffset, size);
    }

    /**
     * Unlocked phase: finds elements that differ between the previous and current snapshot,
     * applies them to the points' caches and collects the changes.
     */
    void diff(MemorySegment previous, MemorySegment current, List<NameChange> names, List<ValueChange> values) {
        long base = bufferOffset;
        long end = base + size;
        long pos = base;
        while (pos < end) {
            long mismatch = MemorySegment.mismatch(previous, pos, end, current, pos, end);
            if (mismatch < 0) {
                break;
            }
            long at = pos + mismatch;
            int address = (int) ((at - base) / elementSize);
            long element = base + (long) address * elementSize;
            long valueStart = element + StringRecord.SIZE;
            long elementEnd = element + elementSize;
            boolean nameDiffers = at < valueStart;
            boolean valueDiffers = !nameDiffers
                    || MemorySegment.mismatch(previous, valueStart, elementEnd, current, valueStart, elementEnd) >= 0;
            MemoryPoint point = points[address];
            if (nameDiffers) {
                NameChange change = point.applyName(current, element);
                if (change != null) {
                    names.add(change);
                    namesChanged = true;
                }
            }
            if (valueDiffers) {
                ValueChange change = point.applyValue(current, valueStart);
                if (change != null) {
                    values.add(change);
                }
            }
            pos = elementEnd;
        }
        if (namesChanged) {
            namesChanged = false;
            rebuildNameIndex();
        }
    }

    /** Point with this name (lowest address wins), as of the last update. */
    MemoryPoint byName(String name) {
        Integer address = nameIndex.get(name);
        return address == null ? null : points[address];
    }

    /** After a clear: all names are gone. */
    void resetNames() {
        nameIndex = Map.of();
    }

    void markNamesChanged() {
        namesChanged = true;
    }

    private void rebuildNameIndex() {
        Map<String, Integer> index = new HashMap<>();
        for (int i = 0; i < points.length; i++) {
            String name = points[i].nameUnchecked();
            if (!name.isEmpty()) {
                index.putIfAbsent(name, i);
            }
        }
        nameIndex = Map.copyOf(index);
    }
}
