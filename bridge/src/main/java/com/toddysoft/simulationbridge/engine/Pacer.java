/*
 * Copyright 2026 Christofer Dutz
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.toddysoft.simulationbridge.engine;

import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Waits for a connection worker's next deadline. For poll intervals below {@value #PRECISE_BELOW_MS} ms (an
 * OIP scene polled every 2–5 ms) it parks until about a millisecond before the deadline and spins the rest,
 * because a timed wait on Windows ends only at the system timer's resolution (15.6 ms by default); longer
 * intervals only park. Either way, work arriving in the queue ends the wait at once.
 *
 * <p>Used by one worker thread; not shared.
 */
final class Pacer {

    /** Intervals below this many milliseconds are kept precisely. */
    static final int PRECISE_BELOW_MS = 10;
    private static final long SPIN_NANOS = TimeUnit.MILLISECONDS.toNanos(1);

    private final boolean precise;

    Pacer(int intervalMs) {
        this.precise = intervalMs < PRECISE_BELOW_MS;
    }

    boolean precise() {
        return precise;
    }

    /**
     * Waits until the deadline ({@link System#nanoTime()}) or until the queue has an item.
     *
     * @return the item taken from the queue, or {@code null} if the deadline came first
     */
    <T> T await(BlockingQueue<T> queue, long deadline) throws InterruptedException {
        long remaining = deadline - System.nanoTime();
        if (remaining <= 0) {
            return queue.poll();
        }
        if (!precise) {
            return queue.poll(remaining, TimeUnit.NANOSECONDS);
        }
        if (remaining > SPIN_NANOS) {
            T item = queue.poll(remaining - SPIN_NANOS, TimeUnit.NANOSECONDS);
            if (item != null) {
                return item;
            }
        }
        while (System.nanoTime() < deadline) {
            T item = queue.poll();
            if (item != null) {
                return item;
            }
            Thread.onSpinWait();
        }
        return queue.poll();
    }
}
