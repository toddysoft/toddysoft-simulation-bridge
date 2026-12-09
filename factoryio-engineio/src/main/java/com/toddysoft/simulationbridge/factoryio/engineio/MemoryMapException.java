// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio;

/** A failure accessing the Engine I/O shared memory, e.g. a Win32 error when opening it. */
public class MemoryMapException extends RuntimeException {

    public MemoryMapException(String message) {
        super(message);
    }

    public MemoryMapException(String message, Throwable cause) {
        super(message, cause);
    }
}
