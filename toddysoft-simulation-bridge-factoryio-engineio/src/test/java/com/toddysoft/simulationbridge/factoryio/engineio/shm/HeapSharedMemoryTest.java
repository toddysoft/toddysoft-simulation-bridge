// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio.shm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.foreign.ValueLayout;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class HeapSharedMemoryTest {

    @Test
    void segmentIsExactlyTheEngineIoSizeAndZeroed() {
        try (HeapSharedMemory sm = new HeapSharedMemory()) {
            assertEquals(1_297_152L, sm.segment().byteSize());
            for (long i = 0; i < sm.segment().byteSize(); i++) {
                if (sm.segment().get(ValueLayout.JAVA_BYTE, i) != 0) {
                    throw new AssertionError("non-zero byte at " + i);
                }
            }
        }
    }

    @Test
    void lockTimesOutWhileAnotherThreadHoldsIt() throws Exception {
        try (HeapSharedMemory sm = new HeapSharedMemory()) {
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
            long start = System.nanoTime();
            assertEquals(LockResult.TIMED_OUT, sm.lock(Duration.ofMillis(50)));
            assertTrue(System.nanoTime() - start >= 45_000_000L);
            release.countDown();
            holder.join();
            assertEquals(LockResult.ACQUIRED, sm.lock(Duration.ofMillis(50)));
            sm.unlock();
        }
    }

    @Test
    void simulatedResultAffectsExactlyOneCall() {
        try (HeapSharedMemory sm = new HeapSharedMemory()) {
            sm.simulateNextLock(LockResult.TIMED_OUT);
            assertEquals(LockResult.TIMED_OUT, sm.lock(Duration.ofSeconds(1)));
            assertEquals(LockResult.ACQUIRED, sm.lock(Duration.ofSeconds(1)));
            sm.unlock();
            sm.simulateNextLock(LockResult.ABANDONED);
            assertEquals(LockResult.ABANDONED, sm.lock(Duration.ofSeconds(1)));
            sm.unlock(); // abandoned still means "held"
            assertEquals(LockResult.ACQUIRED, sm.lock(Duration.ofSeconds(1)));
            sm.unlock();
        }
    }

    @Test
    void unlockOnAnotherThreadThrows() throws Exception {
        try (HeapSharedMemory sm = new HeapSharedMemory()) {
            assertEquals(LockResult.ACQUIRED, sm.lock(Duration.ofSeconds(1)));
            AtomicReference<Throwable> thrown = new AtomicReference<>();
            Thread other = Thread.ofPlatform().start(() -> {
                try {
                    sm.unlock();
                } catch (Throwable t) {
                    thrown.set(t);
                }
            });
            other.join();
            assertTrue(thrown.get() instanceof IllegalStateException, String.valueOf(thrown.get()));
            sm.unlock();
        }
    }

    @Test
    void accessAfterCloseThrowsInsteadOfCrashing() {
        HeapSharedMemory sm = new HeapSharedMemory();
        sm.close();
        sm.close(); // idempotent
        assertThrows(IllegalStateException.class, () -> sm.segment().get(ValueLayout.JAVA_BYTE, 0));
        assertThrows(IllegalStateException.class, () -> sm.lock(Duration.ofMillis(1)));
    }
}
