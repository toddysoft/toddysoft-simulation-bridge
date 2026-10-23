// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package io.github.chrisdutz.engineio.testutil;

import io.github.chrisdutz.engineio.MemoryBit;
import io.github.chrisdutz.engineio.MemoryByte;
import io.github.chrisdutz.engineio.MemoryDateTime;
import io.github.chrisdutz.engineio.MemoryDouble;
import io.github.chrisdutz.engineio.MemoryFloat;
import io.github.chrisdutz.engineio.MemoryInt;
import io.github.chrisdutz.engineio.MemoryLong;
import io.github.chrisdutz.engineio.MemoryPoint;
import io.github.chrisdutz.engineio.MemoryShort;
import io.github.chrisdutz.engineio.MemoryString;
import io.github.chrisdutz.engineio.MemoryTimeSpan;

/** Sets a {@link GoldenBlocks#VALUES} entry on a point through the public setters. */
public final class PointValues {

    private PointValues() {
    }

    public static void set(MemoryPoint point, Object value) {
        switch (point) {
            case MemoryBit p -> p.set((Boolean) value);
            case MemoryByte p -> p.set((Integer) value);
            case MemoryShort p -> p.set((Short) value);
            case MemoryInt p -> p.set((Integer) value);
            case MemoryLong p -> p.set((Long) value);
            case MemoryFloat p -> p.set((Float) value);
            case MemoryDouble p -> p.set((Double) value);
            case MemoryString p -> p.set((String) value);
            case MemoryDateTime p -> p.setTicks((Long) value);
            case MemoryTimeSpan p -> p.setTicks((Long) value);
        }
    }
}
