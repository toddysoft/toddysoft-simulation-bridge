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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Short poll intervals are kept to the millisecond, and work still wakes the worker at once. */
class PacerTest {

    @ParameterizedTest
    @ValueSource(ints = {2, 5})
    void shortIntervalsEndCloseToTheDeadline(int intervalMs) throws Exception {
        Pacer pacer = new Pacer(intervalMs);
        assertTrue(pacer.precise());
        LinkedBlockingQueue<Object> queue = new LinkedBlockingQueue<>();
        long[] late = new long[500];
        for (int i = 0; i < late.length; i++) {
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(intervalMs);
            assertEquals(null, pacer.await(queue, deadline));
            late[i] = System.nanoTime() - deadline;
            assertTrue(late[i] >= 0, "woke before the deadline");
        }
        Arrays.sort(late);
        long median = late[late.length / 2];
        assertTrue(median <= TimeUnit.MILLISECONDS.toNanos(1), "median lateness " + median + " ns");
    }

    @Test
    void workWakesAtOnce() throws Exception {
        Pacer pacer = new Pacer(5);
        LinkedBlockingQueue<Object> queue = new LinkedBlockingQueue<>();
        Object work = new Object();
        Thread.ofPlatform().start(() -> {
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            queue.offer(work);
        });
        long start = System.nanoTime();
        assertEquals(work, pacer.await(queue, start + TimeUnit.SECONDS.toNanos(5)));
        assertTrue(System.nanoTime() - start < TimeUnit.SECONDS.toNanos(1), "did not wake for the work");
    }

    @Test
    void longIntervalsOnlyPark() {
        assertFalse(new Pacer(10).precise());
        assertFalse(new Pacer(50).precise());
    }
}
