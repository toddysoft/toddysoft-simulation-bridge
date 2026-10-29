// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio;

import java.util.List;
import java.util.Objects;

/**
 * The changes of one group detected by one {@link MemoryMap#update()}. Both lists are
 * unmodifiable and ordered by data type, then address. Process {@code names} before
 * {@code values}.
 */
public record MemoryChanges(MemoryGroup group, List<NameChange> names, List<ValueChange> values) {

    public MemoryChanges {
        Objects.requireNonNull(group, "group");
        names = List.copyOf(names);
        values = List.copyOf(values);
    }
}
