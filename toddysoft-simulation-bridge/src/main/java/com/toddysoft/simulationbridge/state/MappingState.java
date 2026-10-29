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

package com.toddysoft.simulationbridge.state;

import java.time.Instant;

/**
 * Runtime state of one mapping. Immutable.
 *
 * @param cause        why it is failing (or which limit applied), else {@code null}
 * @param since        when the mapping entered its current status
 * @param sourceValue  last value read from the source (Java value), or {@code null}
 * @param targetValue  last value written to the target, or {@code null}
 * @param lastTransfer when a value was last written successfully
 * @param transfers    number of successful writes
 */
public record MappingState(String mappingId, Status status, String cause, Instant since, Object sourceValue, Object targetValue,
                           Instant lastTransfer, long transfers) {

    public enum Status {
        OK, WAITING, DISABLED, PAUSED, LIMITED, FAILING,
        /** The target is held at zero because the source PLC is stale (watchdog). */
        WATCHDOG
    }

    public static MappingState waiting(String mappingId) {
        return new MappingState(mappingId, Status.WAITING, null, Instant.now(), null, null, null, 0);
    }

    public MappingState with(Status newStatus, String newCause) {
        return new MappingState(mappingId, newStatus, newCause, since(newStatus), sourceValue, targetValue, lastTransfer,
            transfers);
    }

    public MappingState withSource(Object value) {
        return new MappingState(mappingId, status, cause, since, value, targetValue, lastTransfer, transfers);
    }

    public MappingState transferred(Object value, Status newStatus, String newCause) {
        return new MappingState(mappingId, newStatus, newCause, since(newStatus), sourceValue, value, Instant.now(),
            transfers + 1);
    }

    private Instant since(Status newStatus) {
        return newStatus == status && since != null ? since : Instant.now();
    }
}
