// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio;

/**
 * The shared mutex could not be acquired within the configured timeout. Nothing was read or
 * written; pending local writes remain pending for the next update.
 */
public class MemoryMapTimeoutException extends MemoryMapException {

    public MemoryMapTimeoutException(String message) {
        super(message);
    }
}
