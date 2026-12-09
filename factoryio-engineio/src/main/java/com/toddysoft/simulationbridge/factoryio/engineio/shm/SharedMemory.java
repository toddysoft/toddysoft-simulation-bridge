// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio.shm;

import java.lang.foreign.MemorySegment;
import java.time.Duration;

/**
 * The Engine I/O shared memory region together with its cross-process lock.
 *
 * <p><b>Threading:</b> the lock is thread-affine. {@link #unlock()} must be called on the same
 * thread that obtained the lock (as {@link LockResult#ACQUIRED} or {@link LockResult#ABANDONED}).
 * For the Windows implementation this means the same OS thread, so lock and unlock must not be
 * spread across a virtual thread's blocking operations. Implementations are not required to
 * support concurrent lock calls from several threads; {@code MemoryMap} serializes them.
 *
 * <p>After {@link #close()} the segment is invalid and any access throws
 * {@link IllegalStateException}.
 */
public interface SharedMemory extends AutoCloseable {

    /** Size of the Engine I/O region in bytes. */
    long SIZE = 1_297_152;

    /** The {@link #SIZE}-byte region. */
    MemorySegment segment();

    /** Waits up to {@code timeout} for the cross-process lock. */
    LockResult lock(Duration timeout);

    /** Releases the lock; must be called on the thread that obtained it. */
    void unlock();

    /** Releases all resources. Idempotent. */
    @Override
    void close();
}
