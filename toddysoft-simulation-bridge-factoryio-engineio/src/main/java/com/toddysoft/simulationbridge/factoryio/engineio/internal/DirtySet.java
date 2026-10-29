// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio.internal;

import java.util.concurrent.atomic.AtomicLongArray;
import java.util.function.IntConsumer;

/** A lock-free set of dirty addresses (one bit per element) that can be drained without allocating. */
public final class DirtySet {

    private final AtomicLongArray words;

    public DirtySet(int size) {
        this.words = new AtomicLongArray((size + 63) >>> 6);
    }

    public void mark(int address) {
        int word = address >>> 6;
        long bit = 1L << (address & 63);
        if ((words.get(word) & bit) == 0) {
            words.getAndAccumulate(word, bit, (a, b) -> a | b);
        }
    }

    /** Removes all marked addresses and passes each to {@code action}, in ascending order. */
    public void drain(IntConsumer action) {
        for (int w = 0; w < words.length(); w++) {
            if (words.get(w) == 0) {
                continue;
            }
            long bits = words.getAndSet(w, 0);
            while (bits != 0) {
                int bit = Long.numberOfTrailingZeros(bits);
                action.accept((w << 6) + bit);
                bits &= bits - 1;
            }
        }
    }

    /** Discards all marks. */
    public void clear() {
        for (int w = 0; w < words.length(); w++) {
            words.set(w, 0);
        }
    }
}
