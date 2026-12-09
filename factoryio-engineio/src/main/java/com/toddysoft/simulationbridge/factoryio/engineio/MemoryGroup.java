// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio;

/**
 * The three groups of Engine I/O points, in shared-memory order.
 *
 * <p>Note that the original SDK's {@code MemoryType} enum uses a different order
 * ({@code Memory, Input, Output}).
 */
public enum MemoryGroup {
    /** Sensors: written by Factory I/O, read by controllers. */
    INPUT,
    /** Actuators: written by controllers, read by Factory I/O. */
    OUTPUT,
    /** Generic data exchange. */
    MEMORY
}
