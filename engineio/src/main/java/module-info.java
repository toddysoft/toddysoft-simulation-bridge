// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.

/**
 * Java access to Factory I/O's Engine I/O shared memory.
 *
 * <p>Start with {@link io.github.chrisdutz.engineio.MemoryMap}. The Windows implementation uses
 * the FFM API, so applications must grant native access to this module
 * ({@code --enable-native-access=io.github.chrisdutz.engineio}, or {@code ALL-UNNAMED} on the
 * class path).
 */
module io.github.chrisdutz.engineio {
    exports io.github.chrisdutz.engineio;
    exports io.github.chrisdutz.engineio.shm;
}
