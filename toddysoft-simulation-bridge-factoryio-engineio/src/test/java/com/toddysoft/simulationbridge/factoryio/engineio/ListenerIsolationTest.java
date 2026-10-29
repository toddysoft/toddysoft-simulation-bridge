// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio;

import static com.toddysoft.simulationbridge.factoryio.engineio.MemoryGroup.INPUT;
import static com.toddysoft.simulationbridge.factoryio.engineio.MemoryGroup.OUTPUT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.toddysoft.simulationbridge.factoryio.engineio.shm.HeapSharedMemory;
import com.toddysoft.simulationbridge.factoryio.engineio.shm.LockResult;
import com.toddysoft.simulationbridge.factoryio.engineio.shm.RawMemoryAccess;
import com.toddysoft.simulationbridge.factoryio.engineio.shm.SharedMemory;
import java.lang.foreign.MemorySegment;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class ListenerIsolationTest {

    @Test
    void everyListenerReceivesEventsAndFailuresAreIsolated() {
        List<Throwable> errors = new ArrayList<>();
        try (HeapSharedMemory sm = new HeapSharedMemory();
             MemoryMap map = new MemoryMap(sm, MemoryMapOptions.builder().errorHandler(errors::add).build())) {
            AtomicInteger a = new AtomicInteger();
            AtomicInteger c = new AtomicInteger();
            RuntimeException boom = new RuntimeException("boom");
            MemoryChangeListener first = e -> a.incrementAndGet();
            map.addListener(INPUT, first);
            map.addListener(INPUT, e -> {
                throw boom;
            });
            map.addListener(INPUT, e -> c.incrementAndGet());
            new RawMemoryAccess(sm).writeBit(INPUT, 0, true);
            map.update();
            assertEquals(1, a.get());
            assertEquals(1, c.get());
            assertEquals(1, errors.size());
            assertSame(boom, errors.get(0));

            map.removeListener(INPUT, first);
            new RawMemoryAccess(sm).writeBit(INPUT, 0, false);
            map.update();
            assertEquals(1, a.get());
            assertEquals(2, c.get());
        }
    }

    @Test
    void listenersRunOnCallingThreadAfterTheMutexIsReleased() {
        TrackingSharedMemory sm = new TrackingSharedMemory();
        try (MemoryMap map = new MemoryMap(sm)) {
            AtomicBoolean ran = new AtomicBoolean();
            Thread caller = Thread.currentThread();
            map.addListener(OUTPUT, e -> {
                assertSame(caller, Thread.currentThread());
                assertTrue(!sm.locked, "mutex must be released during listener calls");
                ran.set(true);
            });
            new RawMemoryAccess(sm).writeInt(OUTPUT, 0, 1);
            map.update();
            assertTrue(ran.get());
        }
    }

    @Test
    void noEventsForOwnWrites() {
        try (HeapSharedMemory sm = new HeapSharedMemory(); MemoryMap map = new MemoryMap(sm)) {
            List<MemoryChanges> events = new ArrayList<>();
            map.addListener(OUTPUT, events::add);
            map.update();
            map.intValue(OUTPUT, 3).set(5);
            map.bit(OUTPUT, 3).setName("Motor");
            map.update();
            map.update();
            assertTrue(events.isEmpty(), events.toString());
            assertEquals(3, map.bit(OUTPUT, "Motor").orElseThrow().address());
        }
    }

    /** Wraps a HeapSharedMemory and records whether the lock is currently held. */
    static final class TrackingSharedMemory implements SharedMemory {
        final HeapSharedMemory delegate = new HeapSharedMemory();
        volatile boolean locked;

        @Override
        public MemorySegment segment() {
            return delegate.segment();
        }

        @Override
        public LockResult lock(Duration timeout) {
            LockResult r = delegate.lock(timeout);
            if (r != LockResult.TIMED_OUT) {
                locked = true;
            }
            return r;
        }

        @Override
        public void unlock() {
            locked = false;
            delegate.unlock();
        }

        @Override
        public void close() {
            delegate.close();
        }
    }
}
