// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

/** Identifies one block of shared memory: all points of one type within one group. */
public record BlockId(MemoryGroup group, DataType type) {

    private static final Set<BlockId> ALL;

    static {
        Set<BlockId> all = new LinkedHashSet<>();
        for (MemoryGroup g : MemoryGroup.values()) {
            for (DataType t : DataType.values()) {
                all.add(new BlockId(g, t));
            }
        }
        ALL = Collections.unmodifiableSet(all);
    }

    public BlockId {
        Objects.requireNonNull(group, "group");
        Objects.requireNonNull(type, "type");
    }

    /** All 30 blocks, in shared-memory order (group, then type). Unmodifiable. */
    public static Set<BlockId> all() {
        return ALL;
    }
}
