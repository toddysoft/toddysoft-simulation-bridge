// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio;

import com.toddysoft.simulationbridge.factoryio.engineio.internal.Layout;
import com.toddysoft.simulationbridge.factoryio.engineio.internal.StringRecord;
import com.toddysoft.simulationbridge.factoryio.engineio.shm.LockResult;
import com.toddysoft.simulationbridge.factoryio.engineio.shm.SharedMemory;
import com.toddysoft.simulationbridge.factoryio.engineio.shm.WindowsSharedMemory;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.locks.ReentrantLock;

/**
 * A connection to the Engine I/O shared memory of a locally running Factory I/O.
 *
 * <p>Every point (3 groups &times; 10 types) is represented by a stable {@link MemoryPoint}
 * object holding a cached name and value. Only {@link #update()} (and the explicit, destructive
 * {@link #clear()}) touch shared memory: an update writes all locally changed points, reads
 * everything else, and then notifies listeners about the differences.
 *
 * <pre>{@code
 * try (MemoryMap map = MemoryMap.open()) {
 *     map.update();
 *     MemoryBit sensor = map.bit(MemoryGroup.INPUT, "Diffuse Sensor 1").orElseThrow();
 *     MemoryBit conveyor = map.bit(MemoryGroup.OUTPUT, 0);
 *     conveyor.set(sensor.get());
 *     map.update();
 * }
 * }</pre>
 *
 * <p><b>Threading model.</b>
 * <ul>
 *   <li>Point getters and setters, lookups and listener registration are thread-safe and never
 *       block on shared memory.</li>
 *   <li>{@code update()} calls are serialized internally. Use one thread for updates, e.g. a
 *       {@link MemoryMapPoller}; with several updating threads, listener events of different
 *       updates may be delivered concurrently.</li>
 *   <li>{@code update()} holds the cross-process mutex only to write changed points and copy the
 *       synced blocks; diffing and listener calls happen after releasing it.</li>
 *   <li>The Win32 mutex is owned by an OS thread, so {@code update()} must run on a platform
 *       thread. Calling it from a virtual thread throws {@link IllegalStateException}.</li>
 *   <li>Listeners run on the thread calling {@code update()}, after the mutex is released.</li>
 * </ul>
 *
 * <p>Using the map (or any of its points) after {@link #close()} throws
 * {@link IllegalStateException}.
 */
public final class MemoryMap implements AutoCloseable {

    private static final int GROUPS = MemoryGroup.values().length;
    private static final int TYPES = DataType.values().length;

    private static final int RUNNING = 496;
    private static final int PAUSED = 497;
    private static final int RESET = 498;
    private static final int TIME_SCALE = 240;
    private static final int CAMERA_INDEX = 240;

    private final SharedMemory sharedMemory;
    private final MemoryMapOptions options;
    private final Arena arena = Arena.ofShared();
    private final BlockSync[] blocks = new BlockSync[GROUPS * TYPES];
    private final BlockSync[] synced;
    private final ReentrantLock updateLock = new ReentrantLock();
    private final List<List<NameChange>> nameChanges = new ArrayList<>(GROUPS);
    private final List<List<ValueChange>> valueChanges = new ArrayList<>(GROUPS);
    private final List<CopyOnWriteArrayList<MemoryChangeListener>> listeners = new ArrayList<>(GROUPS);

    private MemorySegment previous;
    private MemorySegment current;
    private volatile boolean open = true;

    private volatile long lastLockWaitNanos;
    private volatile long lastLockHoldNanos;
    private volatile long updateCount;
    private volatile long timeoutCount;
    private volatile long abandonedCount;

    /** Opens the Engine I/O shared memory of the local Factory I/O (Windows only), all blocks. */
    public static MemoryMap open() {
        return open(MemoryMapOptions.defaults());
    }

    /**
     * Opens the Engine I/O shared memory (Windows only). Creates it if Factory I/O hasn't yet;
     * never modifies it.
     *
     * @throws UnsupportedOperationException on other operating systems
     * @throws MemoryMapException            if the shared memory or mutex can't be opened
     */
    public static MemoryMap open(MemoryMapOptions options) {
        WindowsSharedMemory sm = WindowsSharedMemory.open(options.mappingName(), options.mutexName());
        try {
            return new MemoryMap(sm, options);
        } catch (RuntimeException e) {
            sm.close();
            throw e;
        }
    }

    /** Uses the given shared memory (e.g. a {@code HeapSharedMemory}) with default options. */
    public MemoryMap(SharedMemory sharedMemory) {
        this(sharedMemory, MemoryMapOptions.defaults());
    }

    /** Uses the given shared memory, which this map owns and closes. */
    public MemoryMap(SharedMemory sharedMemory, MemoryMapOptions options) {
        this.sharedMemory = Objects.requireNonNull(sharedMemory, "sharedMemory");
        this.options = Objects.requireNonNull(options, "options");
        MemorySegment shm = sharedMemory.segment();
        if (shm.byteSize() != Layout.TOTAL_SIZE) {
            throw new IllegalArgumentException("shared memory must be " + Layout.TOTAL_SIZE + " bytes, is "
                    + shm.byteSize());
        }
        List<BlockSync> syncedList = new ArrayList<>();
        int bufferOffset = 0;
        for (BlockId id : options.syncedBlocks()) {
            MemoryPoint[] points = new MemoryPoint[id.type().count()];
            for (int a = 0; a < points.length; a++) {
                points[a] = createPoint(id.group(), id.type(), a);
            }
            BlockSync block = new BlockSync(id, points, shm, bufferOffset);
            blocks[index(id.group(), id.type())] = block;
            syncedList.add(block);
            bufferOffset += block.size();
        }
        this.synced = syncedList.toArray(new BlockSync[0]);
        this.previous = arena.allocate(bufferOffset);
        this.current = arena.allocate(bufferOffset);
        for (int g = 0; g < GROUPS; g++) {
            nameChanges.add(new ArrayList<>());
            valueChanges.add(new ArrayList<>());
            listeners.add(new CopyOnWriteArrayList<>());
        }
    }

    private MemoryPoint createPoint(MemoryGroup g, DataType t, int a) {
        return switch (t) {
            case BIT -> new MemoryBit(this, g, a);
            case BYTE -> new MemoryByte(this, g, a);
            case SHORT -> new MemoryShort(this, g, a);
            case INT -> new MemoryInt(this, g, a);
            case LONG -> new MemoryLong(this, g, a);
            case FLOAT -> new MemoryFloat(this, g, a);
            case DOUBLE -> new MemoryDouble(this, g, a);
            case STRING -> new MemoryString(this, g, a);
            case DATE_TIME -> new MemoryDateTime(this, g, a);
            case TIME_SPAN -> new MemoryTimeSpan(this, g, a);
        };
    }

    private static int index(MemoryGroup g, DataType t) {
        return g.ordinal() * TYPES + t.ordinal();
    }

    // ---- synchronization -----------------------------------------------------------------------

    /**
     * Synchronizes with shared memory: writes every locally changed point, reads all others, then
     * notifies listeners (on this thread, after releasing the shared mutex).
     *
     * @throws MemoryMapTimeoutException if the shared mutex isn't acquired within the lock timeout;
     *                                   nothing is changed and local writes stay pending
     * @throws IllegalStateException     if called on a virtual thread or after {@link #close()}
     */
    public void update() {
        checkPlatformThread();
        ensureOpen();
        MemoryChanges[] events;
        boolean abandoned;
        updateLock.lock();
        try {
            ensureOpen();
            abandoned = lockShared();
            try {
                for (BlockSync block : synced) {
                    block.writeDirty();
                }
                for (BlockSync block : synced) {
                    block.copyTo(current);
                }
            } finally {
                unlockShared();
            }
            for (int g = 0; g < GROUPS; g++) {
                nameChanges.get(g).clear();
                valueChanges.get(g).clear();
            }
            for (BlockSync block : synced) {
                int g = block.id.group().ordinal();
                block.diff(previous, current, nameChanges.get(g), valueChanges.get(g));
            }
            MemorySegment swap = previous;
            previous = current;
            current = swap;
            updateCount = updateCount + 1;
            events = collectEvents();
        } finally {
            updateLock.unlock();
        }
        if (abandoned && options.abandonedHandler() != null) {
            options.abandonedHandler().run();
        }
        if (events != null) {
            deliver(events);
        }
    }

    /**
     * <b>Destructive:</b> resets the names and values of all synced blocks to empty/zero in shared
     * memory, wiping the tag names Factory I/O wrote there. Pending local changes are discarded.
     *
     * @throws MemoryMapTimeoutException if the shared mutex isn't acquired within the lock timeout
     */
    public void clear() {
        checkPlatformThread();
        ensureOpen();
        updateLock.lock();
        try {
            ensureOpen();
            boolean abandoned = lockShared();
            try {
                MemorySegment shm = sharedMemory.segment();
                for (BlockSync block : synced) {
                    DataType t = block.id.type();
                    int valueSize = Layout.valueSize(t);
                    for (MemoryPoint point : block.points) {
                        long element = Layout.elementOffset(block.id.group(), t, point.address());
                        StringRecord.encode(shm, element, "");
                        if (t == DataType.STRING) {
                            // like the original: an empty record, leaving old payload bytes in place
                            StringRecord.encode(shm, element + StringRecord.SIZE, "");
                        } else {
                            shm.asSlice(element + StringRecord.SIZE, valueSize).fill((byte) 0);
                        }
                    }
                }
            } finally {
                unlockShared();
            }
            for (BlockSync block : synced) {
                block.dirty.clear();
                for (MemoryPoint point : block.points) {
                    point.resetLocked();
                }
                block.resetNames();
            }
            // Snapshot no longer matches the caches: start over, so the next update re-reads everything.
            previous.fill((byte) 0);
            if (abandoned && options.abandonedHandler() != null) {
                options.abandonedHandler().run();
            }
        } finally {
            updateLock.unlock();
        }
    }

    private boolean lockShared() {
        long start = System.nanoTime();
        LockResult result = sharedMemory.lock(options.lockTimeout());
        long acquired = System.nanoTime();
        lastLockWaitNanos = acquired - start;
        lockAcquiredAt = acquired;
        if (result == LockResult.TIMED_OUT) {
            timeoutCount = timeoutCount + 1;
            throw new MemoryMapTimeoutException("Engine I/O mutex not acquired within " + options.lockTimeout());
        }
        if (result == LockResult.ABANDONED) {
            abandonedCount = abandonedCount + 1;
            return true;
        }
        return false;
    }

    private long lockAcquiredAt;

    private void unlockShared() {
        sharedMemory.unlock();
        lastLockHoldNanos = System.nanoTime() - lockAcquiredAt;
    }

    private MemoryChanges[] collectEvents() {
        MemoryChanges[] events = null;
        for (int g = 0; g < GROUPS; g++) {
            List<NameChange> names = nameChanges.get(g);
            List<ValueChange> values = valueChanges.get(g);
            if (names.isEmpty() && values.isEmpty()) {
                continue;
            }
            if (events == null) {
                events = new MemoryChanges[GROUPS];
            }
            events[g] = new MemoryChanges(MemoryGroup.values()[g], names, values);
        }
        return events;
    }

    private void deliver(MemoryChanges[] events) {
        for (int g = 0; g < GROUPS; g++) {
            if (events[g] == null) {
                continue;
            }
            for (MemoryChangeListener listener : listeners.get(g)) {
                try {
                    listener.onChanges(events[g]);
                } catch (Throwable t) {
                    try {
                        options.errorHandler().accept(t);
                    } catch (Throwable ignored) {
                        // an error handler must not break the update either
                    }
                }
            }
        }
    }

    private static void checkPlatformThread() {
        if (Thread.currentThread().isVirtual()) {
            throw new IllegalStateException("MemoryMap update/clear must run on a platform thread: the Engine I/O "
                    + "mutex is owned by an OS thread, and a virtual thread may move between OS threads "
                    + "between acquiring and releasing it. Use a platform thread or MemoryMapPoller.");
        }
    }

    // ---- listeners -----------------------------------------------------------------------------

    /** Registers a listener for changes of one group. Any number of listeners may be registered. */
    public void addListener(MemoryGroup group, MemoryChangeListener listener) {
        listeners.get(group.ordinal()).add(Objects.requireNonNull(listener, "listener"));
    }

    public void removeListener(MemoryGroup group, MemoryChangeListener listener) {
        listeners.get(group.ordinal()).remove(listener);
    }

    // ---- points by address ---------------------------------------------------------------------

    /**
     * The point at {@code address}.
     *
     * @throws IndexOutOfBoundsException if the address is outside {@code 0..type.count()-1}
     * @throws IllegalStateException     if the block isn't synced or the map is closed
     */
    @SuppressWarnings("unchecked")
    public <P extends MemoryPoint> P point(MemoryGroup group, DataType type, int address) {
        BlockSync block = block(group, type);
        Objects.checkIndex(address, type.count());
        return (P) block.points[address];
    }

    /** All points of one block, unmodifiable, in address order. */
    public List<MemoryPoint> points(MemoryGroup group, DataType type) {
        return block(group, type).pointList;
    }

    public MemoryBit bit(MemoryGroup group, int address) {
        return point(group, DataType.BIT, address);
    }

    public MemoryByte byteValue(MemoryGroup group, int address) {
        return point(group, DataType.BYTE, address);
    }

    public MemoryShort shortValue(MemoryGroup group, int address) {
        return point(group, DataType.SHORT, address);
    }

    public MemoryInt intValue(MemoryGroup group, int address) {
        return point(group, DataType.INT, address);
    }

    public MemoryLong longValue(MemoryGroup group, int address) {
        return point(group, DataType.LONG, address);
    }

    public MemoryFloat floatValue(MemoryGroup group, int address) {
        return point(group, DataType.FLOAT, address);
    }

    public MemoryDouble doubleValue(MemoryGroup group, int address) {
        return point(group, DataType.DOUBLE, address);
    }

    public MemoryString string(MemoryGroup group, int address) {
        return point(group, DataType.STRING, address);
    }

    public MemoryDateTime dateTime(MemoryGroup group, int address) {
        return point(group, DataType.DATE_TIME, address);
    }

    public MemoryTimeSpan timeSpan(MemoryGroup group, int address) {
        return point(group, DataType.TIME_SPAN, address);
    }

    // ---- points by name ------------------------------------------------------------------------

    /**
     * The point of the given type carrying {@code name} as of the last update (the lowest address
     * if several do).
     */
    @SuppressWarnings("unchecked")
    public <P extends MemoryPoint> Optional<P> point(MemoryGroup group, DataType type, String name) {
        return Optional.ofNullable((P) block(group, type).byName(name));
    }

    /** The point of any type carrying {@code name}, searching types in {@link DataType} order. */
    public Optional<MemoryPoint> find(MemoryGroup group, String name) {
        ensureOpen();
        for (DataType t : DataType.values()) {
            BlockSync block = blocks[index(group, t)];
            if (block != null) {
                MemoryPoint p = block.byName(name);
                if (p != null) {
                    return Optional.of(p);
                }
            }
        }
        return Optional.empty();
    }

    public Optional<MemoryBit> bit(MemoryGroup group, String name) {
        return point(group, DataType.BIT, name);
    }

    public Optional<MemoryByte> byteValue(MemoryGroup group, String name) {
        return point(group, DataType.BYTE, name);
    }

    public Optional<MemoryShort> shortValue(MemoryGroup group, String name) {
        return point(group, DataType.SHORT, name);
    }

    public Optional<MemoryInt> intValue(MemoryGroup group, String name) {
        return point(group, DataType.INT, name);
    }

    public Optional<MemoryLong> longValue(MemoryGroup group, String name) {
        return point(group, DataType.LONG, name);
    }

    public Optional<MemoryFloat> floatValue(MemoryGroup group, String name) {
        return point(group, DataType.FLOAT, name);
    }

    public Optional<MemoryDouble> doubleValue(MemoryGroup group, String name) {
        return point(group, DataType.DOUBLE, name);
    }

    public Optional<MemoryString> string(MemoryGroup group, String name) {
        return point(group, DataType.STRING, name);
    }

    public Optional<MemoryDateTime> dateTime(MemoryGroup group, String name) {
        return point(group, DataType.DATE_TIME, name);
    }

    public Optional<MemoryTimeSpan> timeSpan(MemoryGroup group, String name) {
        return point(group, DataType.TIME_SPAN, name);
    }

    // ---- reserved addresses --------------------------------------------------------------------

    /** Inputs bit 496: the simulation is running. */
    public boolean isRunning() {
        return bit(MemoryGroup.INPUT, RUNNING).get();
    }

    /** Inputs bit 497: the simulation is paused. */
    public boolean isPaused() {
        return bit(MemoryGroup.INPUT, PAUSED).get();
    }

    /** Inputs bit 498: the simulation is resetting. */
    public boolean isResetting() {
        return bit(MemoryGroup.INPUT, RESET).get();
    }

    /** Inputs float 240: the simulation time scale. */
    public float timeScale() {
        return floatValue(MemoryGroup.INPUT, TIME_SCALE).get();
    }

    /** Outputs bit 496: request the simulation to run (written by the next update). */
    public void setRun(boolean run) {
        bit(MemoryGroup.OUTPUT, RUNNING).set(run);
    }

    /** Outputs bit 497: request the simulation to pause (written by the next update). */
    public void setPause(boolean pause) {
        bit(MemoryGroup.OUTPUT, PAUSED).set(pause);
    }

    /** Outputs bit 498: request the simulation to reset (written by the next update). */
    public void setReset(boolean reset) {
        bit(MemoryGroup.OUTPUT, RESET).set(reset);
    }

    /** Outputs int 240: select the camera (written by the next update). */
    public void setCameraIndex(int index) {
        intValue(MemoryGroup.OUTPUT, CAMERA_INDEX).set(index);
    }

    // ---- statistics ----------------------------------------------------------------------------

    /** Time the last update waited for the shared mutex, in nanoseconds. */
    public long lastLockWaitNanos() {
        return lastLockWaitNanos;
    }

    /** Time the last update held the shared mutex, in nanoseconds. */
    public long lastLockHoldNanos() {
        return lastLockHoldNanos;
    }

    /** Number of completed updates. */
    public long updateCount() {
        return updateCount;
    }

    /** Number of updates that failed because the mutex wasn't acquired in time. */
    public long timeoutCount() {
        return timeoutCount;
    }

    /** Number of times the mutex was found abandoned by a crashed holder. */
    public long abandonedCount() {
        return abandonedCount;
    }

    // ---- lifecycle -----------------------------------------------------------------------------

    /** The synced blocks, in shared-memory order. */
    public Set<BlockId> syncedBlocks() {
        return options.syncedBlocks();
    }

    public boolean isOpen() {
        return open;
    }

    /** Closes the map and its shared memory. Idempotent. */
    @Override
    public void close() {
        if (!open) {
            return;
        }
        updateLock.lock();
        try {
            if (!open) {
                return;
            }
            open = false;
        } finally {
            updateLock.unlock();
        }
        try {
            sharedMemory.close();
        } finally {
            arena.close();
        }
    }

    // ---- package-private hooks -----------------------------------------------------------------

    void ensureOpen() {
        if (!open) {
            throw new IllegalStateException("MemoryMap is closed");
        }
    }

    void markDirty(MemoryPoint point) {
        blocks[index(point.group(), point.type())].dirty.mark(point.address());
    }

    private BlockSync block(MemoryGroup group, DataType type) {
        ensureOpen();
        BlockSync block = blocks[index(group, type)];
        if (block == null) {
            throw new IllegalStateException("block " + group + " " + type + " is not synced by this MemoryMap");
        }
        return block;
    }
}
