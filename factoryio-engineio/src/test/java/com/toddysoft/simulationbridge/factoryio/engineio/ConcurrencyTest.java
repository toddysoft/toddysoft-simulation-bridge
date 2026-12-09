// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio;

import static com.toddysoft.simulationbridge.factoryio.engineio.MemoryGroup.OUTPUT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.toddysoft.simulationbridge.factoryio.engineio.shm.HeapSharedMemory;
import com.toddysoft.simulationbridge.factoryio.engineio.shm.LockResult;
import com.toddysoft.simulationbridge.factoryio.engineio.shm.RawMemoryAccess;
import com.toddysoft.simulationbridge.factoryio.engineio.shm.SharedMemory;
import java.lang.foreign.MemorySegment;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

class ConcurrencyTest {

    private static final int THREADS = 8;
    private static final int SETS_PER_THREAD = 12_500;
    private static final int OWNED = 16;
    private static final int SHARED_BASE = 200;
    private static final int SHARED = 16;
    private static final DataType[] TYPES = {DataType.INT, DataType.LONG, DataType.DOUBLE, DataType.STRING};

    private static void set(MemoryMap map, DataType type, int address, long value) {
        switch (type) {
            case INT -> map.intValue(OUTPUT, address).set((int) value);
            case LONG -> map.longValue(OUTPUT, address).set(value);
            case DOUBLE -> map.doubleValue(OUTPUT, address).set(value);
            case STRING -> map.string(OUTPUT, address).set(Long.toString(value));
            default -> throw new IllegalArgumentException(type.toString());
        }
    }

    private static long read(RawMemoryAccess raw, DataType type, int address) {
        return switch (type) {
            case INT -> raw.readInt(OUTPUT, address);
            case LONG -> raw.readLong(OUTPUT, address);
            case DOUBLE -> (long) raw.readDouble(OUTPUT, address);
            case STRING -> Long.parseLong(raw.readString(OUTPUT, address));
            default -> throw new IllegalArgumentException(type.toString());
        };
    }

    private static long value(int thread, int round, int typeIndex, int slot) {
        return thread * 1_000_000L + round * 1_000L + typeIndex * 100L + slot;
    }

    @RepeatedTest(3)
    void noWriteIsLostUnderConcurrentSettersAndUpdates() throws Exception {
        try (HeapSharedMemory sm = new HeapSharedMemory(); MemoryMap map = new MemoryMap(sm)) {
            // every shared point starts with a parseable string
            for (int a = 0; a < 256; a++) {
                map.string(OUTPUT, a).set("0");
            }
            map.update();
            RawMemoryAccess raw = new RawMemoryAccess(sm);
            AtomicBoolean done = new AtomicBoolean();
            AtomicInteger lostWrites = new AtomicInteger();
            // Each round, every thread writes one final value to each of its owned points. After the
            // round, two more completed updates must have written all of them, so every lost write
            // is detected (rather than rescued by a later write to the same point).
            int rounds = SETS_PER_THREAD / (OWNED * TYPES.length);
            CyclicBarrier roundDone = new CyclicBarrier(THREADS, () -> {
                long target = map.updateCount() + 2;
                while (map.updateCount() < target) {
                    Thread.onSpinWait();
                }
            });
            AtomicReference<Throwable> failure = new AtomicReference<>();
            CyclicBarrier barrier = new CyclicBarrier(THREADS);
            CountDownLatch[] turn = new CountDownLatch[THREADS + 1];
            for (int i = 0; i <= THREADS; i++) {
                turn[i] = new CountDownLatch(i == 0 ? 0 : 1);
            }

            Thread updater = Thread.ofPlatform().start(() -> {
                try {
                    while (!done.get()) {
                        map.update();
                    }
                } catch (Throwable t) {
                    failure.compareAndSet(null, t);
                }
            });
            List<Thread> setters = new ArrayList<>();
            for (int t = 0; t < THREADS; t++) {
                int thread = t;
                setters.add(Thread.ofPlatform().start(() -> {
                    try {
                        ThreadLocalRandom random = ThreadLocalRandom.current();
                        for (int round = 0; round < rounds; round++) {
                            for (int ti = 0; ti < TYPES.length; ti++) {
                                for (int slot = 0; slot < OWNED; slot++) {
                                    set(map, TYPES[ti], thread * OWNED + slot, value(thread, round, ti, slot));
                                    set(map, TYPES[random.nextInt(TYPES.length)], SHARED_BASE + random.nextInt(SHARED),
                                            random.nextInt(1_000_000));
                                }
                            }
                            roundDone.await();
                            for (int ti = 0; ti < TYPES.length; ti++) {
                                for (int slot = 0; slot < OWNED; slot++) {
                                    if (read(raw, TYPES[ti], thread * OWNED + slot) != value(thread, round, ti, slot)) {
                                        lostWrites.incrementAndGet();
                                    }
                                }
                            }
                        }
                        barrier.await();
                        turn[thread].await();
                        for (DataType type : TYPES) {
                            for (int a = 0; a < SHARED; a++) {
                                set(map, type, SHARED_BASE + a, -(thread + 1));
                            }
                        }
                        turn[thread + 1].countDown();
                    } catch (Throwable e) {
                        failure.compareAndSet(null, e);
                    }
                }));
            }
            for (Thread s : setters) {
                s.join();
            }
            done.set(true);
            updater.join();
            assertNull(failure.get());
            map.update();

            assertEquals(0, lostWrites.get(), "lost writes on owned points");
            for (DataType type : TYPES) {
                for (int a = 0; a < SHARED; a++) {
                    assertEquals(-THREADS, read(raw, type, SHARED_BASE + a), type + " shared " + a);
                }
            }
        }
    }

    @Test
    void concurrentUpdatesNeverOverlapTheirLockedPhase() throws Exception {
        CountingSharedMemory sm = new CountingSharedMemory();
        try (MemoryMap map = new MemoryMap(sm)) {
            AtomicReference<Throwable> failure = new AtomicReference<>();
            List<Thread> threads = new ArrayList<>();
            for (int t = 0; t < 4; t++) {
                threads.add(Thread.ofPlatform().start(() -> {
                    try {
                        for (int i = 0; i < 200; i++) {
                            map.update();
                        }
                    } catch (Throwable e) {
                        failure.compareAndSet(null, e);
                    }
                }));
            }
            for (Thread t : threads) {
                t.join();
            }
            assertNull(failure.get());
            assertEquals(1, sm.maxHolders.get());
            assertEquals(800, map.updateCount());
        }
    }

    /** Counts concurrent holders of the lock. */
    static final class CountingSharedMemory implements SharedMemory {
        final HeapSharedMemory delegate = new HeapSharedMemory();
        final AtomicInteger holders = new AtomicInteger();
        final AtomicInteger maxHolders = new AtomicInteger();

        @Override
        public MemorySegment segment() {
            return delegate.segment();
        }

        @Override
        public LockResult lock(Duration timeout) {
            LockResult r = delegate.lock(timeout);
            if (r != LockResult.TIMED_OUT) {
                maxHolders.accumulateAndGet(holders.incrementAndGet(), Math::max);
            }
            return r;
        }

        @Override
        public void unlock() {
            holders.decrementAndGet();
            delegate.unlock();
        }

        @Override
        public void close() {
            delegate.close();
        }
    }
}
