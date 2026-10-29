// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.toddysoft.simulationbridge.factoryio.engineio.shm.HeapSharedMemory;
import com.toddysoft.simulationbridge.factoryio.engineio.shm.LockResult;
import com.toddysoft.simulationbridge.factoryio.engineio.shm.RawMemoryAccess;
import com.toddysoft.simulationbridge.factoryio.engineio.shm.SharedMemory;
import java.lang.foreign.MemorySegment;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class MemoryMapPollerTest {

    private static void await(java.util.function.BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("condition not reached in time");
            }
            Thread.sleep(5);
        }
    }

    @Test
    void pollsAtTheRequestedRateOnAPlatformThread() throws Exception {
        try (HeapSharedMemory sm = new HeapSharedMemory(); MemoryMap map = new MemoryMap(sm)) {
            AtomicReference<Thread> listenerThread = new AtomicReference<>();
            map.addListener(MemoryGroup.INPUT, e -> listenerThread.set(Thread.currentThread()));
            new RawMemoryAccess(sm).writeBit(MemoryGroup.INPUT, 0, true);
            try (MemoryMapPoller poller = MemoryMapPoller.start(map, Duration.ofMillis(5), t -> { })) {
                assertTrue(poller.isRunning());
                Thread.sleep(1000);
                long cycles = poller.cycles();
                assertTrue(cycles >= 100 && cycles <= 260, "cycles in 1 s at 5 ms: " + cycles);
            }
            assertFalse(listenerThread.get().isVirtual());
            assertTrue(listenerThread.get().getName().startsWith("engineio-poller"), listenerThread.get().getName());
        }
    }

    @Test
    void errorsGoToTheHandlerAndPollingContinues() throws Exception {
        List<Throwable> errors = new CopyOnWriteArrayList<>();
        try (HeapSharedMemory sm = new HeapSharedMemory(); MemoryMap map = new MemoryMap(sm)) {
            try (MemoryMapPoller poller = MemoryMapPoller.start(map, Duration.ofMillis(2), errors::add)) {
                await(() -> poller.cycles() > 5);
                sm.simulateNextLock(LockResult.TIMED_OUT);
                await(() -> !errors.isEmpty());
                long after = poller.cycles();
                await(() -> poller.cycles() > after + 5);
                assertEquals(1, poller.errors());
                assertInstanceOf(MemoryMapTimeoutException.class, errors.get(0));
            }
        }
    }

    @Test
    void overrunsAreCountedNotQueued() throws Exception {
        try (MemoryMap map = new MemoryMap(new SlowSharedMemory(Duration.ofMillis(20)))) {
            try (MemoryMapPoller poller = MemoryMapPoller.start(map, Duration.ofMillis(5), t -> { })) {
                Thread.sleep(500);
                assertTrue(poller.overruns() > 5, "overruns: " + poller.overruns());
                // cycles bounded by the 20 ms update time, i.e. missed cycles are not caught up
                assertTrue(poller.cycles() <= 30, "cycles: " + poller.cycles());
            }
        }
    }

    @Test
    void closeStopsAndIsIdempotent() throws Exception {
        try (HeapSharedMemory sm = new HeapSharedMemory(); MemoryMap map = new MemoryMap(sm)) {
            MemoryMapPoller poller = MemoryMapPoller.start(map, Duration.ofMillis(1), t -> { });
            await(() -> poller.cycles() > 0);
            poller.close();
            poller.close();
            assertFalse(poller.isRunning());
            long cycles = poller.cycles();
            Thread.sleep(50);
            assertEquals(cycles, poller.cycles());
        }
    }

    @Test
    void stopsWhenTheMapIsClosed() throws Exception {
        List<Throwable> errors = new CopyOnWriteArrayList<>();
        HeapSharedMemory sm = new HeapSharedMemory();
        MemoryMap map = new MemoryMap(sm);
        try (MemoryMapPoller poller = MemoryMapPoller.start(map, Duration.ofMillis(1), errors::add)) {
            await(() -> poller.cycles() > 0);
            map.close();
            await(() -> !poller.isRunning());
            assertTrue(errors.size() <= 1, "no error flood after close: " + errors.size());
        }
    }

    /** Takes {@code delay} for every lock, to make updates slower than the poll interval. */
    static final class SlowSharedMemory implements SharedMemory {
        private final HeapSharedMemory delegate = new HeapSharedMemory();
        private final long delayNanos;

        SlowSharedMemory(Duration delay) {
            this.delayNanos = delay.toNanos();
        }

        @Override
        public MemorySegment segment() {
            return delegate.segment();
        }

        @Override
        public LockResult lock(Duration timeout) {
            java.util.concurrent.locks.LockSupport.parkNanos(delayNanos);
            return delegate.lock(timeout);
        }

        @Override
        public void unlock() {
            delegate.unlock();
        }

        @Override
        public void close() {
            delegate.close();
        }
    }
}
