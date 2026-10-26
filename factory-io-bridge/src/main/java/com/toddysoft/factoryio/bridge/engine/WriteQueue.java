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

package com.toddysoft.factoryio.bridge.engine;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Pending writes of one connection: the latest value per target address (FR-013). A new value replaces a
 * pending one, so a slow target is always written its most recent value last and memory stays bounded;
 * {@link #drain()} takes everything pending for one batched write request (FR-014); {@link #putAll} adds
 * values that changed together so that no drain splits them. Thread-safe.
 */
final class WriteQueue {

    /** One pending write: the value for the driver and the mapping it belongs to. */
    record Pending(Object value, String mappingId) {
    }

    private final Map<String, Pending> pending = new LinkedHashMap<>();

    synchronized void put(String address, Object value, String mappingId) {
        pending.put(address, new Pending(value, mappingId));
    }

    /** Adds several writes at once (address → pending): a concurrent {@link #drain()} takes all or none. */
    synchronized void putAll(Map<String, Pending> writes) {
        pending.putAll(writes);
    }

    synchronized boolean isEmpty() {
        return pending.isEmpty();
    }

    /** Removes and returns all pending writes (address → pending), in the order they were first queued. */
    synchronized Map<String, Pending> drain() {
        Map<String, Pending> batch = new LinkedHashMap<>(pending);
        pending.clear();
        return batch;
    }

    synchronized void clear() {
        pending.clear();
    }
}
