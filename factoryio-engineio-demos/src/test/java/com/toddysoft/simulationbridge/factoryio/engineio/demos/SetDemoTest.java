// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio.demos;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.toddysoft.simulationbridge.factoryio.engineio.DataType;
import com.toddysoft.simulationbridge.factoryio.engineio.MemoryGroup;
import com.toddysoft.simulationbridge.factoryio.engineio.MemoryMap;
import com.toddysoft.simulationbridge.factoryio.engineio.shm.HeapSharedMemory;
import com.toddysoft.simulationbridge.factoryio.engineio.shm.RawMemoryAccess;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/** Runs the set command against a heap-backed shared memory with names written by a fake Factory I/O. */
class SetDemoTest {

    private static String run(MemoryMap map, String... args) throws InterruptedException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        SetDemo.set(map, SetDemo.Command.parse(args), new PrintStream(buffer, true, StandardCharsets.UTF_8), 0);
        return buffer.toString(StandardCharsets.UTF_8);
    }

    @Test
    void writesAFloatByName() throws Exception {
        try (HeapSharedMemory sm = new HeapSharedMemory(); MemoryMap map = new MemoryMap(sm)) {
            RawMemoryAccess factoryIo = new RawMemoryAccess(sm);
            factoryIo.writeName(MemoryGroup.OUTPUT, DataType.FLOAT, 3, "Fill valve");
            String out = run(map, "output", "float", "Fill valve", "5.0");
            assertEquals(5.0f, factoryIo.readFloat(MemoryGroup.OUTPUT, 3));
            assertTrue(out.contains("OUTPUT FLOAT(3) Fill valve: 0.0 -> 5.0"), out);
            assertTrue(out.contains("Read back after 0 ms: 5.0"), out);
        }
    }

    @Test
    void writesByAddressAndParsesEachType() throws Exception {
        try (HeapSharedMemory sm = new HeapSharedMemory(); MemoryMap map = new MemoryMap(sm)) {
            RawMemoryAccess raw = new RawMemoryAccess(sm);
            run(map, "output", "bit", "7", "on");
            run(map, "memory", "int", "2", "-42");
            run(map, "memory", "string", "0", "hello");
            run(map, "memory", "timespan", "1", "PT1.5S");
            assertTrue(raw.readBit(MemoryGroup.OUTPUT, 7));
            assertEquals(-42, raw.readInt(MemoryGroup.MEMORY, 2));
            assertEquals("hello", raw.readString(MemoryGroup.MEMORY, 0));
            assertEquals(Duration.ofMillis(1500).toNanos() / 100, raw.readTimeSpanTicks(MemoryGroup.MEMORY, 1));
        }
    }

    @Test
    void warnsWhenWritingAnInput() throws Exception {
        try (HeapSharedMemory sm = new HeapSharedMemory(); MemoryMap map = new MemoryMap(sm)) {
            assertTrue(run(map, "input", "bit", "0", "1").contains("will likely overwrite"));
        }
    }

    @Test
    void rejectsBadArguments() {
        assertThrows(IllegalArgumentException.class, () -> SetDemo.Command.parse(new String[] {"output", "float"}));
        assertThrows(IllegalArgumentException.class,
                () -> SetDemo.Command.parse(new String[] {"outputz", "float", "0", "1"}));
        assertThrows(IllegalArgumentException.class,
                () -> SetDemo.Command.parse(new String[] {"output", "real", "0", "1"}));
        try (HeapSharedMemory sm = new HeapSharedMemory(); MemoryMap map = new MemoryMap(sm)) {
            assertThrows(IllegalArgumentException.class, () -> run(map, "output", "float", "0", "abc"));
            assertThrows(IllegalArgumentException.class, () -> run(map, "output", "byte", "0", "300"));
            assertThrows(IllegalArgumentException.class, () -> run(map, "output", "float", "256", "1"));
        }
    }

    @Test
    void listsNamedPointsWhenTheNameIsUnknown() {
        try (HeapSharedMemory sm = new HeapSharedMemory(); MemoryMap map = new MemoryMap(sm)) {
            new RawMemoryAccess(sm).writeName(MemoryGroup.OUTPUT, DataType.FLOAT, 1, "Discharge valve");
            IllegalStateException e = assertThrows(IllegalStateException.class,
                    () -> run(map, "output", "float", "Fill valve", "5"));
            assertTrue(e.getMessage().contains("1=\"Discharge valve\""), e.getMessage());
        }
    }
}
