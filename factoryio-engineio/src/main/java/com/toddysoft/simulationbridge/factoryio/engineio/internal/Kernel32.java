// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio.internal;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.StructLayout;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;

/**
 * FFM downcall handles for the kernel32 functions used by {@code WindowsSharedMemory}. Loaded
 * lazily on first use, so merely loading this class on another OS is harmless.
 *
 * <p>Functions marked "captures" take a call-state segment as first argument, from which
 * {@link #lastError(MemorySegment)} reads {@code GetLastError()}. Callers allocate that segment
 * once ({@link #CAPTURE_LAYOUT}) and reuse it, so that steady-state calls don't allocate.
 */
public final class Kernel32 {

    public static final int PAGE_READWRITE = 0x04;
    public static final int FILE_MAP_WRITE = 0x0002;
    public static final int FILE_MAP_READ = 0x0004;
    public static final int SYNCHRONIZE = 0x0010_0000;
    public static final int MUTEX_MODIFY_STATE = 0x0001;

    public static final int WAIT_OBJECT_0 = 0x0000_0000;
    public static final int WAIT_ABANDONED = 0x0000_0080;
    public static final int WAIT_TIMEOUT = 0x0000_0102;
    public static final int WAIT_FAILED = 0xFFFF_FFFF;
    /** Largest finite timeout for WaitForSingleObject (INFINITE is 0xFFFFFFFF). */
    public static final long MAX_TIMEOUT_MS = 0xFFFF_FFFEL;

    public static final int ERROR_ACCESS_DENIED = 5;
    public static final int ERROR_ALREADY_EXISTS = 183;
    public static final int ERROR_NOT_OWNER = 288;

    /** {@code INVALID_HANDLE_VALUE}, i.e. {@code (HANDLE) -1}: a pagefile-backed mapping. */
    public static final MemorySegment INVALID_HANDLE_VALUE = MemorySegment.ofAddress(-1L);

    public static final StructLayout CAPTURE_LAYOUT = Linker.Option.captureStateLayout();
    private static final long LAST_ERROR_OFFSET =
            CAPTURE_LAYOUT.byteOffset(MemoryLayout.PathElement.groupElement("GetLastError"));

    private Kernel32() {
    }

    public static int lastError(MemorySegment callState) {
        return callState.get(JAVA_INT, LAST_ERROR_OFFSET);
    }

    /** Captures. {@code HANDLE CreateFileMappingW(HANDLE, LPSECURITY_ATTRIBUTES, DWORD, DWORD, DWORD, LPCWSTR)} */
    public static MethodHandle createFileMappingW() {
        return Handles.CREATE_FILE_MAPPING;
    }

    /** Captures. {@code HANDLE OpenFileMappingW(DWORD, BOOL, LPCWSTR)} */
    public static MethodHandle openFileMappingW() {
        return Handles.OPEN_FILE_MAPPING;
    }

    /** Captures. {@code LPVOID MapViewOfFile(HANDLE, DWORD, DWORD, DWORD, SIZE_T)} */
    public static MethodHandle mapViewOfFile() {
        return Handles.MAP_VIEW_OF_FILE;
    }

    /** {@code BOOL UnmapViewOfFile(LPCVOID)} */
    public static MethodHandle unmapViewOfFile() {
        return Handles.UNMAP_VIEW_OF_FILE;
    }

    /** {@code BOOL CloseHandle(HANDLE)} */
    public static MethodHandle closeHandle() {
        return Handles.CLOSE_HANDLE;
    }

    /** Captures. {@code HANDLE CreateMutexW(LPSECURITY_ATTRIBUTES, BOOL, LPCWSTR)} */
    public static MethodHandle createMutexW() {
        return Handles.CREATE_MUTEX;
    }

    /** Captures. {@code HANDLE OpenMutexW(DWORD, BOOL, LPCWSTR)} */
    public static MethodHandle openMutexW() {
        return Handles.OPEN_MUTEX;
    }

    /** Captures. {@code DWORD WaitForSingleObject(HANDLE, DWORD)} */
    public static MethodHandle waitForSingleObject() {
        return Handles.WAIT_FOR_SINGLE_OBJECT;
    }

    /** Captures. {@code BOOL ReleaseMutex(HANDLE)} */
    public static MethodHandle releaseMutex() {
        return Handles.RELEASE_MUTEX;
    }

    /** Lazy holder: only initialised when a handle is first needed (on Windows). */
    private static final class Handles {
        private static final Linker LINKER = Linker.nativeLinker();
        private static final SymbolLookup KERNEL32 = SymbolLookup.libraryLookup("kernel32", Arena.global());
        private static final Linker.Option CAPTURE = Linker.Option.captureCallState("GetLastError");

        static final MethodHandle CREATE_FILE_MAPPING = capturing("CreateFileMappingW",
                FunctionDescriptor.of(ADDRESS, ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT, ADDRESS));
        static final MethodHandle OPEN_FILE_MAPPING = capturing("OpenFileMappingW",
                FunctionDescriptor.of(ADDRESS, JAVA_INT, JAVA_INT, ADDRESS));
        static final MethodHandle MAP_VIEW_OF_FILE = capturing("MapViewOfFile",
                FunctionDescriptor.of(ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_LONG));
        static final MethodHandle UNMAP_VIEW_OF_FILE = plain("UnmapViewOfFile",
                FunctionDescriptor.of(JAVA_INT, ADDRESS));
        static final MethodHandle CLOSE_HANDLE = plain("CloseHandle",
                FunctionDescriptor.of(JAVA_INT, ADDRESS));
        static final MethodHandle CREATE_MUTEX = capturing("CreateMutexW",
                FunctionDescriptor.of(ADDRESS, ADDRESS, JAVA_INT, ADDRESS));
        static final MethodHandle OPEN_MUTEX = capturing("OpenMutexW",
                FunctionDescriptor.of(ADDRESS, JAVA_INT, JAVA_INT, ADDRESS));
        static final MethodHandle WAIT_FOR_SINGLE_OBJECT = capturing("WaitForSingleObject",
                FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT));
        static final MethodHandle RELEASE_MUTEX = capturing("ReleaseMutex",
                FunctionDescriptor.of(JAVA_INT, ADDRESS));

        private static MethodHandle capturing(String name, FunctionDescriptor descriptor) {
            return LINKER.downcallHandle(KERNEL32.find(name).orElseThrow(), descriptor, CAPTURE);
        }

        private static MethodHandle plain(String name, FunctionDescriptor descriptor) {
            return LINKER.downcallHandle(KERNEL32.find(name).orElseThrow(), descriptor);
        }
    }
}
