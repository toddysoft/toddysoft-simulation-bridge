// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio;

/** A point's name changed in shared memory. An empty {@code newName} means the name was cleared. */
public record NameChange(MemoryGroup group, DataType type, int address, String oldName, String newName) {
}
