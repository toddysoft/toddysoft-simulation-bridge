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

package com.toddysoft.simulationbridge.factoryio.driver.web.connection;

import org.apache.plc4x.java.api.messages.PlcSubscriptionEvent;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** Collects subscription events for assertions (test-jar). */
public final class Events implements Consumer<PlcSubscriptionEvent> {

    private final LinkedBlockingQueue<PlcSubscriptionEvent> queue = new LinkedBlockingQueue<>();
    private final List<PlcSubscriptionEvent> all = new ArrayList<>();

    @Override
    public void accept(PlcSubscriptionEvent event) {
        synchronized (all) {
            all.add(event);
        }
        queue.add(event);
    }

    /** Waits for the next event matching the condition, skipping others; fails after the timeout. */
    public PlcSubscriptionEvent await(Predicate<PlcSubscriptionEvent> condition, Duration timeout) throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (true) {
            long left = deadline - System.nanoTime();
            PlcSubscriptionEvent event = left <= 0 ? null : queue.poll(left, TimeUnit.NANOSECONDS);
            if (event == null) {
                throw new AssertionError("no matching event within " + timeout + "; received " + count());
            }
            if (condition.test(event)) {
                return event;
            }
        }
    }

    public PlcSubscriptionEvent await(Duration timeout) throws InterruptedException {
        return await(e -> true, timeout);
    }

    /** Forgets queued events (the total count is kept). */
    public void drain() {
        queue.clear();
    }

    /** Events received since the last {@link #drain()} that were not awaited. */
    public int queued() {
        return queue.size();
    }

    public int count() {
        synchronized (all) {
            return all.size();
        }
    }
}
