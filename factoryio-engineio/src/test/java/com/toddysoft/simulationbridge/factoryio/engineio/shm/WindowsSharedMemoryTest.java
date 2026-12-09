// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio.shm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.toddysoft.simulationbridge.factoryio.engineio.MemoryMapException;
import com.toddysoft.simulationbridge.factoryio.engineio.internal.Kernel32;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

/** Runs against real Win32 objects with unique names, so it never touches a running Factory I/O. */
@EnabledOnOs(OS.WINDOWS)
class WindowsSharedMemoryTest {

    private static String unique(String kind) {
        return "EngineIO.Test." + kind + "." + UUID.randomUUID();
    }

    @Test
    void twoInstancesShareMemory() {
        String mapping = unique("Map");
        String mutex = unique("Mutex");
        try (WindowsSharedMemory a = WindowsSharedMemory.open(mapping, mutex);
             WindowsSharedMemory b = WindowsSharedMemory.open(mapping, mutex)) {
            assertEquals(SharedMemory.SIZE, a.segment().byteSize());
            a.segment().set(ValueLayout.JAVA_INT, 1000, 0x12345678);
            assertEquals(0x12345678, b.segment().get(ValueLayout.JAVA_INT, 1000));
        }
    }

    @Test
    void lockTimesOutWhileHeldByAnotherThread() throws Exception {
        try (WindowsSharedMemory sm = WindowsSharedMemory.open(unique("Map"), unique("Mutex"))) {
            CountDownLatch held = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            Thread holder = Thread.ofPlatform().start(() -> {
                assertEquals(LockResult.ACQUIRED, sm.lock(Duration.ofSeconds(1)));
                held.countDown();
                try {
                    release.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                sm.unlock();
            });
            held.await();
            assertEquals(LockResult.TIMED_OUT, sm.lock(Duration.ofMillis(50)));
            release.countDown();
            holder.join();
            assertEquals(LockResult.ACQUIRED, sm.lock(Duration.ofMillis(500)));
            sm.unlock();
        }
    }

    @Test
    void mutexOfTerminatedThreadIsReportedAbandoned() throws Exception {
        try (WindowsSharedMemory sm = WindowsSharedMemory.open(unique("Map"), unique("Mutex"))) {
            Thread holder = Thread.ofPlatform().start(() -> assertEquals(LockResult.ACQUIRED, sm.lock(Duration.ofSeconds(1))));
            holder.join(); // OS thread exits while owning the mutex
            assertEquals(LockResult.ABANDONED, sm.lock(Duration.ofSeconds(1)));
            sm.unlock();
        }
    }

    @Test
    void unlockOnNonOwnerThreadFails() throws Exception {
        try (WindowsSharedMemory sm = WindowsSharedMemory.open(unique("Map"), unique("Mutex"))) {
            Throwable[] thrown = new Throwable[1];
            Thread other = Thread.ofPlatform().start(() -> {
                try {
                    sm.unlock();
                } catch (Throwable t) {
                    thrown[0] = t;
                }
            });
            other.join();
            assertTrue(thrown[0] instanceof MemoryMapException, String.valueOf(thrown[0]));
        }
    }

    @Test
    void existingSmallerMappingIsRejected() throws Throwable {
        String mapping = unique("Map");
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment state = arena.allocate(Kernel32.CAPTURE_LAYOUT);
            MemorySegment name = arena.allocateFrom(mapping, StandardCharsets.UTF_16LE);
            MemorySegment small = (MemorySegment) Kernel32.createFileMappingW().invokeExact(state,
                    Kernel32.INVALID_HANDLE_VALUE, MemorySegment.NULL, Kernel32.PAGE_READWRITE, 0, 4096, name);
            assertTrue(!small.equals(MemorySegment.NULL), "creating the small mapping failed");
            try {
                MemoryMapException e = assertThrows(MemoryMapException.class,
                        () -> WindowsSharedMemory.open(mapping, unique("Mutex")));
                assertTrue(e.getMessage().contains("smaller"), e.getMessage());
            } finally {
                int ignored = (int) Kernel32.closeHandle().invokeExact(small);
            }
        }
    }

    @Test
    void useAfterCloseThrows() {
        WindowsSharedMemory sm = WindowsSharedMemory.open(unique("Map"), unique("Mutex"));
        MemorySegment segment = sm.segment();
        sm.close();
        sm.close();
        assertThrows(IllegalStateException.class, () -> segment.get(ValueLayout.JAVA_BYTE, 0));
        assertThrows(IllegalStateException.class, () -> sm.lock(Duration.ofMillis(1)));
    }

    @Test
    void lockAndUnlockDoNotAllocate() {
        var bean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        try (WindowsSharedMemory sm = WindowsSharedMemory.open(unique("Map"), unique("Mutex"))) {
            Duration timeout = Duration.ofSeconds(1);
            for (int i = 0; i < 20_000; i++) {
                sm.lock(timeout);
                sm.unlock();
            }
            // A one-off JVM allocation (e.g. during recompilation) can land in any single round; an
            // allocation per call shows up in every round, so the quietest round decides.
            long calibrate = bean.getCurrentThreadAllocatedBytes();
            long overhead = bean.getCurrentThreadAllocatedBytes() - calibrate;
            long[] rounds = new long[5];
            for (int r = 0; r < rounds.length; r++) {
                long before = bean.getCurrentThreadAllocatedBytes();
                for (int i = 0; i < 10_000; i++) {
                    sm.lock(timeout);
                    sm.unlock();
                }
                rounds[r] = Math.max(0, bean.getCurrentThreadAllocatedBytes() - before - overhead);
            }
            long quietest = Arrays.stream(rounds).min().orElseThrow();
            assertEquals(0, quietest / 10_000, "bytes allocated per 10,000 lock/unlock, per round: "
                    + Arrays.toString(rounds));
        }
    }
}
