// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio.internal;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

/** Conversions between .NET ticks (100 ns units) and {@link LocalDateTime} / {@link Duration}. */
public final class DotNetTicks {

    /** .NET {@code DateTime.MinValue}: tick 0. */
    public static final LocalDateTime EPOCH = LocalDateTime.of(1, 1, 1, 0, 0);
    /** Ticks of .NET {@code DateTime.MaxValue} (9999-12-31T23:59:59.9999999). */
    public static final long MAX_DATE_TIME_TICKS = 3_155_378_975_999_999_999L;

    private static final long TICKS_PER_SECOND = 10_000_000L;
    private static final int NANOS_PER_TICK = 100;
    private static final LocalDateTime MAX = EPOCH.plusSeconds(MAX_DATE_TIME_TICKS / TICKS_PER_SECOND)
            .plusNanos((MAX_DATE_TIME_TICKS % TICKS_PER_SECOND) * NANOS_PER_TICK);

    private DotNetTicks() {
    }

    public static long fromLocalDateTime(LocalDateTime value) {
        if (value == null) {
            throw new IllegalArgumentException("date-time must not be null");
        }
        if (value.isBefore(EPOCH) || value.isAfter(MAX)) {
            throw new IllegalArgumentException("date-time outside the .NET DateTime range: " + value);
        }
        if (value.getNano() % NANOS_PER_TICK != 0) {
            throw new IllegalArgumentException("date-time is not a whole multiple of 100 ns: " + value);
        }
        long seconds = ChronoUnit.SECONDS.between(EPOCH, value);
        return seconds * TICKS_PER_SECOND + value.getNano() / NANOS_PER_TICK;
    }

    public static LocalDateTime toLocalDateTime(long ticks) {
        if (ticks < 0 || ticks > MAX_DATE_TIME_TICKS) {
            throw new IllegalArgumentException("ticks outside the .NET DateTime range: " + ticks);
        }
        return EPOCH.plusSeconds(ticks / TICKS_PER_SECOND).plusNanos((ticks % TICKS_PER_SECOND) * NANOS_PER_TICK);
    }

    public static long fromDuration(Duration value) {
        if (value == null) {
            throw new IllegalArgumentException("duration must not be null");
        }
        if (value.getNano() % NANOS_PER_TICK != 0) {
            throw new IllegalArgumentException("duration is not a whole multiple of 100 ns: " + value);
        }
        long seconds = value.getSeconds();
        long subTicks = value.getNano() / NANOS_PER_TICK;
        if (seconds < 0 && subTicks > 0) {
            // Fold the positive fraction into the seconds first, so Long.MIN_VALUE ticks don't overflow.
            seconds++;
            subTicks -= TICKS_PER_SECOND;
        }
        try {
            return Math.addExact(Math.multiplyExact(seconds, TICKS_PER_SECOND), subTicks);
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException("duration does not fit in .NET ticks: " + value, e);
        }
    }

    public static Duration toDuration(long ticks) {
        return Duration.ofSeconds(Math.floorDiv(ticks, TICKS_PER_SECOND),
                Math.floorMod(ticks, TICKS_PER_SECOND) * NANOS_PER_TICK);
    }
}
