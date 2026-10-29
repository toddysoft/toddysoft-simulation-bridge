// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio.internal;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.toddysoft.simulationbridge.factoryio.engineio.testutil.Golden;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.Map;
import org.junit.jupiter.api.Test;

class StringRecordTest {

    private static final Map<String, Golden.Case> GOLDEN = Golden.load("string-records.txt");

    private static String cycle(int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) {
            sb.append((char) ('a' + i % 26));
        }
        return sb.toString();
    }

    private static final Map<String, String> VALUES = Map.of(
            "empty", "",
            "one", "A",
            "diffuse", "Diffuse Sensor 1",
            "ascii63", cycle(63),
            "ascii64", cycle(64),
            "umlaut", "Füllstand °C",
            "surrogate", "Smile 😀");

    private static MemorySegment prefilled() {
        MemorySegment seg = Arena.ofAuto().allocate(137);
        seg.fill((byte) 0xAA);
        return seg;
    }

    @Test
    void encodesExactlyLikeTheOriginal() {
        for (var entry : VALUES.entrySet()) {
            MemorySegment seg = prefilled();
            StringRecord.encode(seg, 0, entry.getValue());
            assertArrayEquals(GOLDEN.get(entry.getKey()).bytes(), seg.toArray(ValueLayout.JAVA_BYTE), entry.getKey());
        }
    }

    @Test
    void shorterOverLongerLeavesOldPayloadBytes() {
        MemorySegment seg = prefilled();
        StringRecord.encode(seg, 0, "Diffuse Sensor 1");
        StringRecord.encode(seg, 0, "A");
        assertArrayEquals(GOLDEN.get("shorter-over-longer").bytes(), seg.toArray(ValueLayout.JAVA_BYTE));
        assertEquals("A", StringRecord.decode(seg, 0));
    }

    @Test
    void decodesEveryGoldenCase() {
        for (var entry : VALUES.entrySet()) {
            MemorySegment seg = MemorySegment.ofArray(GOLDEN.get(entry.getKey()).bytes());
            assertEquals(entry.getValue(), StringRecord.decode(seg, 0), entry.getKey());
        }
    }

    @Test
    void hashOfEmptyIsZero() {
        assertEquals(0L, StringRecord.hash(""));
    }

    @Test
    void decodeEdgeCases() {
        MemorySegment seg = Arena.ofAuto().allocate(137);
        // length byte > 128 is treated as 128
        for (int i = 0; i < 64; i++) {
            seg.set(ValueLayout.JAVA_CHAR_UNALIGNED.withOrder(java.nio.ByteOrder.LITTLE_ENDIAN), 9 + 2L * i, 'x');
        }
        seg.set(ValueLayout.JAVA_BYTE, 0, (byte) 200);
        assertEquals("x".repeat(64), StringRecord.decode(seg, 0));
        // odd length: trailing byte decodes as U+FFFD
        seg.set(ValueLayout.JAVA_BYTE, 0, (byte) 3);
        assertEquals("x�", StringRecord.decode(seg, 0));
        // length 0 -> "" (never null)
        seg.set(ValueLayout.JAVA_BYTE, 0, (byte) 0);
        assertEquals("", StringRecord.decode(seg, 0));
    }

    @Test
    void validation() {
        assertEquals("", StringRecord.validate(null));
        assertEquals(cycle(64), StringRecord.validate(cycle(64)));
        assertThrows(IllegalArgumentException.class, () -> StringRecord.validate(cycle(65)));
        assertThrows(IllegalArgumentException.class, () -> StringRecord.validate("bad \uD83D end"));
        assertThrows(IllegalArgumentException.class, () -> StringRecord.validate("bad \uDE00"));
        assertEquals("Smile 😀", StringRecord.validate("Smile 😀"));
    }
}
