// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio.shm;

import com.toddysoft.simulationbridge.factoryio.engineio.MemoryMapException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;

/**
 * An in-process stand-in for the Engine I/O shared memory: a zeroed {@link #SIZE}-byte native
 * segment and an in-process lock. Works on any OS. Use it to test code built on
 * {@code MemoryMap} without Factory I/O, together with {@link RawMemoryAccess} to play the
 * Factory I/O side:
 *
 * <pre>{@code
 * try (HeapSharedMemory sm = new HeapSharedMemory();
 *      MemoryMap map = new MemoryMap(sm)) {
 *     RawMemoryAccess factoryIo = new RawMemoryAccess(sm);
 *     factoryIo.writeName(MemoryGroup.INPUT, DataType.BIT, 0, "Diffuse Sensor 1");
 *     factoryIo.writeBit(MemoryGroup.INPUT, 0, true);
 *     map.update();
 *     assert map.bit(MemoryGroup.INPUT, "Diffuse Sensor 1").orElseThrow().get();
 * }
 * }</pre>
 *
 * <p>{@link #simulateNextLock(LockResult)} makes the next {@link #lock(Duration)} call report a
 * timeout or an abandoned lock, to test error handling.
 */
public final class HeapSharedMemory implements SharedMemory {

    private final Arena arena = Arena.ofShared();
    private final MemorySegment segment = arena.allocate(SIZE);
    private final ReentrantLock lock = new ReentrantLock();
    private final AtomicReference<LockResult> simulated = new AtomicReference<>();
    private volatile boolean closed;

    public HeapSharedMemory() {
    }

    @Override
    public MemorySegment segment() {
        return segment;
    }

    /**
     * Makes the next {@link #lock(Duration)} call return {@code result}: {@link LockResult#TIMED_OUT}
     * returns immediately without locking; {@link LockResult#ABANDONED} acquires the lock and
     * reports it as abandoned. Affects exactly one call.
     */
    public void simulateNextLock(LockResult result) {
        simulated.set(Objects.requireNonNull(result, "result"));
    }

    @Override
    public LockResult lock(Duration timeout) {
        if (closed) {
            throw new IllegalStateException("shared memory is closed");
        }
        LockResult forced = simulated.getAndSet(null);
        if (forced == LockResult.TIMED_OUT) {
            return LockResult.TIMED_OUT;
        }
        try {
            if (!lock.tryLock(timeout.toNanos(), TimeUnit.NANOSECONDS)) {
                return LockResult.TIMED_OUT;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new MemoryMapException("interrupted while waiting for the shared memory lock", e);
        }
        return forced == LockResult.ABANDONED ? LockResult.ABANDONED : LockResult.ACQUIRED;
    }

    @Override
    public void unlock() {
        if (!lock.isHeldByCurrentThread()) {
            throw new IllegalStateException("shared memory lock is not held by the current thread");
        }
        lock.unlock();
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        synchronized (this) {
            if (!closed) {
                closed = true;
                arena.close();
            }
        }
    }
}
