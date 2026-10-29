// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio.shm;

/** Outcome of {@link SharedMemory#lock(java.time.Duration)}. */
public enum LockResult {
    /** The lock is held by the calling thread. */
    ACQUIRED,
    /** The lock is held by the calling thread; its previous owner terminated without releasing it. */
    ABANDONED,
    /** The lock was not acquired within the timeout; the caller must not call {@code unlock()}. */
    TIMED_OUT
}
