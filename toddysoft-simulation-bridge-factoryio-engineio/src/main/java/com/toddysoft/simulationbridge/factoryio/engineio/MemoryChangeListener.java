// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio;

/**
 * Receives the changes of one group after a {@link MemoryMap#update()}. Called on the thread that
 * called {@code update()}, after the shared mutex has been released.
 */
@FunctionalInterface
public interface MemoryChangeListener {

    void onChanges(MemoryChanges changes);
}
