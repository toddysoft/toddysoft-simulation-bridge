// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.toddysoft.simulationbridge.factoryio.engineio.shm.HeapSharedMemory;
import com.toddysoft.simulationbridge.factoryio.engineio.shm.LockResult;
import com.toddysoft.simulationbridge.factoryio.engineio.shm.RawMemoryAccess;
import com.toddysoft.simulationbridge.factoryio.engineio.shm.SharedMemory;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/**
 * Every known edge case ends in a clear error or a documented report, never a silent
 * no-op or a crash. Where each case is tested:
 *
 * <pre>
 * Edge case                                 | Test
 * ------------------------------------------|---------------------------------------------------------
 * Factory I/O not running (all zero)        | MemoryMapReadTest.gettersBeforeAnyUpdateReturnDefaults,
 *                                           |   MemoryMapLifecycleTest.openingDoesNotModifySharedMemory
 * Existing mapping smaller than expected    | WindowsSharedMemoryTest.existingSmallerMappingIsRejected,
 *                                           |   this.wrongSizedSharedMemoryIsRejected
 * Lock timeout, writes stay pending         | UpdateTimeoutTest, PendingWritesOnTimeoutTest
 * Abandoned lock                            | UpdateTimeoutTest.abandonedLockIsTreatedAsAcquiredAndReported,
 *                                           |   WindowsSharedMemoryTest.mutexOfTerminatedThreadIsReportedAbandoned
 * Use after close                           | MemoryMapLifecycleTest.useAfterCloseThrows, ValidationTest,
 *                                           |   HeapSharedMemoryTest, WindowsSharedMemoryTest.useAfterCloseThrows
 * Name/string 64 accepted, 65 rejected      | ValidationTest, StringRecordTest.validation
 * Byte 0-255                                | ValidationTest
 * Stored length byte > 128                  | StringRecordTest.decodeEdgeCases
 * Unsupported OS                            | MemoryMapLifecycleTest.openOnNonWindowsIsUnsupported,
 *                                           |   FakeFactoryIoExampleTest.realSharedMemoryIsWindowsOnly
 * clear() is destructive and explicit       | ClearTest
 * Stored DateTime ticks out of range        | this.outOfRangeDateTimeTicksFailLoudly
 * Virtual thread                            | VirtualThreadTest
 * Different Windows session                 | documented limitation (README), not testable here
 * </pre>
 */
class ErrorEdgeCasesCoverageTest {

    @Test
    void wrongSizedSharedMemoryIsRejected() {
        SharedMemory tooSmall = new SharedMemory() {
            private final Arena arena = Arena.ofShared();
            private final MemorySegment segment = arena.allocate(4096);

            @Override
            public MemorySegment segment() {
                return segment;
            }

            @Override
            public LockResult lock(Duration timeout) {
                return LockResult.ACQUIRED;
            }

            @Override
            public void unlock() {
            }

            @Override
            public void close() {
                arena.close();
            }
        };
        try (tooSmall) {
            assertThrows(IllegalArgumentException.class, () -> new MemoryMap(tooSmall));
        }
    }

    @Test
    void outOfRangeDateTimeTicksFailLoudly() {
        try (HeapSharedMemory sm = new HeapSharedMemory(); MemoryMap map = new MemoryMap(sm)) {
            new RawMemoryAccess(sm).writeDateTimeTicks(MemoryGroup.INPUT, 0, -5L);
            map.update();
            MemoryDateTime p = map.dateTime(MemoryGroup.INPUT, 0);
            assertEquals(-5L, p.ticks());
            assertThrows(MemoryMapException.class, p::get);
            assertEquals(-5L, p.value()); // boxed value falls back to raw ticks
        }
    }
}
