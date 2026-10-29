// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio;

import java.time.Duration;
import java.time.LocalDateTime;

/**
 * A point's value changed in shared memory. Values are boxed: {@code Boolean}, {@code Integer}
 * (byte and int), {@code Short}, {@code Long}, {@code Float}, {@code Double}, {@code String},
 * {@code LocalDateTime} and {@code Duration}. A DateTime outside the .NET range is reported as
 * its raw ticks ({@code Long}).
 */
public record ValueChange(MemoryGroup group, DataType type, int address, String name,
                          Object oldValue, Object newValue) {

    public boolean newValueAsBoolean() {
        return (Boolean) newValue;
    }

    public int newValueAsInt() {
        return (Integer) newValue;
    }

    public short newValueAsShort() {
        return (Short) newValue;
    }

    public long newValueAsLong() {
        return (Long) newValue;
    }

    public float newValueAsFloat() {
        return (Float) newValue;
    }

    public double newValueAsDouble() {
        return (Double) newValue;
    }

    public String newValueAsString() {
        return (String) newValue;
    }

    public LocalDateTime newValueAsDateTime() {
        return (LocalDateTime) newValue;
    }

    public Duration newValueAsDuration() {
        return (Duration) newValue;
    }
}
