// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.toddysoft.simulationbridge.factoryio.engineio.testutil.Golden;
import com.toddysoft.simulationbridge.factoryio.engineio.testutil.TestLayout;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Map;
import org.junit.jupiter.api.Test;

class DotNetTicksTest {

    private static final Map<String, Golden.Case> BLOCKS = Golden.load("blocks.txt");

    private static long goldenTicks(String id) {
        byte[] element = BLOCKS.get(id).bytes();
        return ByteBuffer.wrap(element, TestLayout.HEADER, 8).order(ByteOrder.LITTLE_ENDIAN).getLong();
    }

    @Test
    void dateTimeMatchesGolden() {
        LocalDateTime value = LocalDateTime.of(2026, 10, 23, 12, 34, 56, 700);
        assertEquals(goldenTicks("datetime-0"), DotNetTicks.fromLocalDateTime(value));
        assertEquals(value, DotNetTicks.toLocalDateTime(goldenTicks("datetime-0")));
        assertEquals(1L, goldenTicks("datetime-255"));
        assertEquals(LocalDateTime.of(1, 1, 1, 0, 0, 0, 100), DotNetTicks.toLocalDateTime(1L));
    }

    @Test
    void dateTimeRange() {
        assertEquals(0L, DotNetTicks.fromLocalDateTime(LocalDateTime.of(1, 1, 1, 0, 0)));
        assertEquals(3_155_378_975_999_999_999L, goldenTicks("datetime-1"));
        LocalDateTime max = LocalDateTime.of(9999, 12, 31, 23, 59, 59, 999_999_900);
        assertEquals(3_155_378_975_999_999_999L, DotNetTicks.fromLocalDateTime(max));
        assertEquals(max, DotNetTicks.toLocalDateTime(3_155_378_975_999_999_999L));
        assertThrows(IllegalArgumentException.class, () -> DotNetTicks.toLocalDateTime(-1));
        assertThrows(IllegalArgumentException.class, () -> DotNetTicks.toLocalDateTime(3_155_378_976_000_000_000L));
        assertThrows(IllegalArgumentException.class, () -> DotNetTicks.fromLocalDateTime(LocalDateTime.of(0, 12, 31, 23, 59)));
        assertThrows(IllegalArgumentException.class, () -> DotNetTicks.fromLocalDateTime(LocalDateTime.of(10000, 1, 1, 0, 0)));
        assertThrows(IllegalArgumentException.class, () -> DotNetTicks.fromLocalDateTime(LocalDateTime.of(2026, 1, 1, 0, 0, 0, 150)));
    }

    @Test
    void durationMatchesGolden() {
        assertEquals(-123_456_789L, goldenTicks("timespan-0"));
        Duration d = DotNetTicks.toDuration(-123_456_789L);
        assertEquals(Duration.ofNanos(-12_345_678_900L), d);
        assertEquals(-123_456_789L, DotNetTicks.fromDuration(d));
        assertEquals(Long.MAX_VALUE, goldenTicks("timespan-1"));
        assertEquals(Long.MAX_VALUE, DotNetTicks.fromDuration(DotNetTicks.toDuration(Long.MAX_VALUE)));
        assertEquals(Long.MIN_VALUE, DotNetTicks.fromDuration(DotNetTicks.toDuration(Long.MIN_VALUE)));
    }

    @Test
    void durationValidation() {
        assertThrows(IllegalArgumentException.class, () -> DotNetTicks.fromDuration(Duration.ofNanos(150)));
        assertThrows(IllegalArgumentException.class, () -> DotNetTicks.fromDuration(Duration.ofSeconds(Long.MAX_VALUE / 1000)));
        assertThrows(IllegalArgumentException.class, () -> DotNetTicks.fromDuration(null));
    }
}
