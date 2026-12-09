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

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Whether each PLC answers: healthy while it is connected and its last good answer (value, write or ping)
 * is younger than the stale time; stale otherwise. Computed whether or not the watchdog is on; the watchdog
 * only acts on it.
 *
 * <p>Thread-safe: updated by the engine's ticker, read by the API.
 */
public final class PlcHealth {

    /**
     * @param healthy whether the PLC answers
     * @param since   when it became healthy or stale
     * @param cause   why it is stale, else {@code null}
     * @param holding how many scene actuators the watchdog holds off for it
     */
    public record Status(String connectionId, boolean healthy, Instant since, String cause, int holding) {
    }

    private final Map<String, Status> statuses = new ConcurrentHashMap<>();

    public List<Status> statuses() {
        return List.copyOf(statuses.values());
    }

    /**
     * Records a PLC's state.
     *
     * @return the new status if it differs from the previous one, else {@code null}
     */
    Status update(String connectionId, boolean healthy, String cause, int holding) {
        Status old = statuses.get(connectionId);
        if (old != null && old.healthy() == healthy && old.holding() == holding
            && java.util.Objects.equals(old.cause(), cause)) {
            return null;
        }
        Instant since = old != null && old.healthy() == healthy ? old.since() : Instant.now();
        Status status = new Status(connectionId, healthy, since, cause, holding);
        statuses.put(connectionId, status);
        return status;
    }

    /** Forgets connections that no longer exist (or are no PLCs); returns their ids. */
    List<String> retain(Set<String> plcs) {
        List<String> gone = new ArrayList<>();
        for (String id : statuses.keySet()) {
            if (!plcs.contains(id)) {
                statuses.remove(id);
                gone.add(id);
            }
        }
        return gone;
    }
}
