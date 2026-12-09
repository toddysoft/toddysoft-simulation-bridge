// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio.shm;

import com.toddysoft.simulationbridge.factoryio.engineio.MemoryMapException;
import com.toddysoft.simulationbridge.factoryio.engineio.MemoryMapOptions;
import com.toddysoft.simulationbridge.factoryio.engineio.internal.Kernel32;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;

/**
 * The real Engine I/O shared memory on Windows: the named file mapping and mutex shared with
 * Factory I/O, accessed through the FFM API.
 *
 * <p>Both objects are created if they don't exist yet (like the original SDK), so the start order
 * relative to Factory I/O doesn't matter. Opening never writes to the shared memory. If the objects
 * exist but were created by a process with higher privileges (e.g. Factory I/O run as
 * administrator), they are opened with minimal rights instead.
 *
 * <p><b>Threading:</b> {@link #lock(Duration)} and {@link #unlock()} reuse one preallocated
 * call-state buffer so they don't allocate; they must not be called concurrently from several
 * threads ({@code MemoryMap} serializes them). The Win32 mutex is owned by the OS thread that
 * acquired it, so {@code unlock()} must run on that same OS thread.
 *
 * <p>Requires native access: {@code --enable-native-access=com.toddysoft.simulationbridge.factoryio.engineio} (or
 * {@code ALL-UNNAMED} on the class path).
 */
public final class WindowsSharedMemory implements SharedMemory {

    private final Arena arena;
    private final MemorySegment callState;
    private final MemorySegment mappingHandle;
    private final MemorySegment mutexHandle;
    private final MemorySegment segment;
    private volatile boolean closed;

    /** Opens the Engine I/O objects ({@code EngineIO.MemoryMappedFile.ID}, {@code EngineIO.Mutex.ID}). */
    public static WindowsSharedMemory open() {
        return open(MemoryMapOptions.DEFAULT_MAPPING_NAME, MemoryMapOptions.DEFAULT_MUTEX_NAME);
    }

    /**
     * Opens (creating if needed) a mapping and mutex with the given names.
     *
     * @throws UnsupportedOperationException if not running on Windows
     * @throws MemoryMapException            on any Win32 failure
     */
    public static WindowsSharedMemory open(String mappingName, String mutexName) {
        if (!isWindows()) {
            throw new UnsupportedOperationException("Engine I/O shared memory is only available on Windows (os.name="
                    + System.getProperty("os.name") + ")");
        }
        return new WindowsSharedMemory(mappingName, mutexName);
    }

    static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows");
    }

    private WindowsSharedMemory(String mappingName, String mutexName) {
        Arena a = Arena.ofShared();
        MemorySegment mapping = MemorySegment.NULL;
        MemorySegment mutex = MemorySegment.NULL;
        try {
            MemorySegment state = a.allocate(Kernel32.CAPTURE_LAYOUT);
            MemorySegment wMapping = a.allocateFrom(mappingName, StandardCharsets.UTF_16LE);
            MemorySegment wMutex = a.allocateFrom(mutexName, StandardCharsets.UTF_16LE);

            mapping = openMapping(state, wMapping, mappingName);
            MemorySegment view = (MemorySegment) Kernel32.mapViewOfFile().invokeExact(state, mapping,
                    Kernel32.FILE_MAP_READ | Kernel32.FILE_MAP_WRITE, 0, 0, SIZE);
            if (view.equals(MemorySegment.NULL)) {
                throw new MemoryMapException("MapViewOfFile(" + mappingName + ", " + SIZE + " bytes) failed, error "
                        + Kernel32.lastError(state) + ". If the mapping already existed it may be smaller than "
                        + "expected (different Engine I/O version?).");
            }
            MemorySegment mapped = view.reinterpret(SIZE, a, WindowsSharedMemory::unmap);
            mutex = openMutex(state, wMutex, mutexName);

            this.arena = a;
            this.callState = state;
            this.mappingHandle = mapping;
            this.mutexHandle = mutex;
            this.segment = mapped;
        } catch (Throwable t) {
            a.close(); // unmaps the view if it was mapped
            closeHandle(mutex);
            closeHandle(mapping);
            if (t instanceof RuntimeException re) {
                throw re;
            }
            if (t instanceof Error e) {
                throw e;
            }
            throw new MemoryMapException("opening Engine I/O shared memory failed", t);
        }
    }

    private static MemorySegment openMapping(MemorySegment state, MemorySegment wName, String name) throws Throwable {
        MemorySegment h = (MemorySegment) Kernel32.createFileMappingW().invokeExact(state,
                Kernel32.INVALID_HANDLE_VALUE, MemorySegment.NULL, Kernel32.PAGE_READWRITE, 0, (int) SIZE, wName);
        if (!h.equals(MemorySegment.NULL)) {
            return h;
        }
        int error = Kernel32.lastError(state);
        if (error == Kernel32.ERROR_ACCESS_DENIED) {
            h = (MemorySegment) Kernel32.openFileMappingW().invokeExact(state,
                    Kernel32.FILE_MAP_READ | Kernel32.FILE_MAP_WRITE, 0, wName);
            if (!h.equals(MemorySegment.NULL)) {
                return h;
            }
            error = Kernel32.lastError(state);
        }
        throw new MemoryMapException("CreateFileMappingW(" + name + ") failed, error " + error
                + (error == Kernel32.ERROR_ACCESS_DENIED
                ? " (access denied: run this program at the same elevation as Factory I/O)" : ""));
    }

    private static MemorySegment openMutex(MemorySegment state, MemorySegment wName, String name) throws Throwable {
        MemorySegment h = (MemorySegment) Kernel32.createMutexW().invokeExact(state, MemorySegment.NULL, 0, wName);
        if (!h.equals(MemorySegment.NULL)) {
            return h;
        }
        int error = Kernel32.lastError(state);
        if (error == Kernel32.ERROR_ACCESS_DENIED) {
            h = (MemorySegment) Kernel32.openMutexW().invokeExact(state,
                    Kernel32.SYNCHRONIZE | Kernel32.MUTEX_MODIFY_STATE, 0, wName);
            if (!h.equals(MemorySegment.NULL)) {
                return h;
            }
            error = Kernel32.lastError(state);
        }
        throw new MemoryMapException("CreateMutexW(" + name + ") failed, error " + error
                + (error == Kernel32.ERROR_ACCESS_DENIED
                ? " (access denied: run this program at the same elevation as Factory I/O)" : ""));
    }

    @Override
    public MemorySegment segment() {
        return segment;
    }

    @Override
    public LockResult lock(Duration timeout) {
        if (closed) {
            throw new IllegalStateException("shared memory is closed");
        }
        long ms = Math.min(Math.max(timeout.toMillis(), 0), Kernel32.MAX_TIMEOUT_MS);
        int result;
        try {
            result = (int) Kernel32.waitForSingleObject().invokeExact(callState, mutexHandle, (int) ms);
        } catch (Throwable t) {
            throw new MemoryMapException("WaitForSingleObject failed", t);
        }
        return switch (result) {
            case Kernel32.WAIT_OBJECT_0 -> LockResult.ACQUIRED;
            case Kernel32.WAIT_ABANDONED -> LockResult.ABANDONED;
            case Kernel32.WAIT_TIMEOUT -> LockResult.TIMED_OUT;
            default -> throw new MemoryMapException("WaitForSingleObject failed with result " + result
                    + ", error " + Kernel32.lastError(callState));
        };
    }

    @Override
    public void unlock() {
        if (closed) {
            throw new IllegalStateException("shared memory is closed");
        }
        int ok;
        try {
            ok = (int) Kernel32.releaseMutex().invokeExact(callState, mutexHandle);
        } catch (Throwable t) {
            throw new MemoryMapException("ReleaseMutex failed", t);
        }
        if (ok == 0) {
            int error = Kernel32.lastError(callState);
            throw new MemoryMapException("ReleaseMutex failed, error " + error
                    + (error == Kernel32.ERROR_NOT_OWNER ? " (mutex not owned by this OS thread)" : ""));
        }
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        synchronized (this) {
            if (closed) {
                return;
            }
            closed = true;
            try {
                arena.close(); // unmaps the view; later segment access throws IllegalStateException
            } finally {
                closeHandle(mutexHandle);
                closeHandle(mappingHandle);
            }
        }
    }

    private static void unmap(MemorySegment view) {
        try {
            int ignored = (int) Kernel32.unmapViewOfFile().invokeExact(view);
        } catch (Throwable t) {
            throw new MemoryMapException("UnmapViewOfFile failed", t);
        }
    }

    private static void closeHandle(MemorySegment handle) {
        if (handle == null || handle.equals(MemorySegment.NULL)) {
            return;
        }
        try {
            int ignored = (int) Kernel32.closeHandle().invokeExact(handle);
        } catch (Throwable t) {
            throw new MemoryMapException("CloseHandle failed", t);
        }
    }
}
