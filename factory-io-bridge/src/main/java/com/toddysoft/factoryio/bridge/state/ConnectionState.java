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

package com.toddysoft.factoryio.bridge.state;

import java.time.Instant;

/**
 * Runtime state of one connection (data-model.md "Connection" state). Immutable.
 *
 * @param error       last error, while failing or driver-missing
 * @param since       when the current status began
 * @param nextAttempt next connection attempt, while failing
 */
public record ConnectionState(String connectionId, Status status, String error, Instant since, Instant nextAttempt,
                              Capabilities capabilities) {

    public enum Status {
        CONNECTING, CONNECTED, FAILING, DRIVER_MISSING, STOPPED
    }

    /** What the driver reports through {@code PlcConnection.getMetadata()}. */
    public record Capabilities(boolean read, boolean write, boolean subscribe, boolean browse) {
        public static final Capabilities NONE = new Capabilities(false, false, false, false);
    }

    public static ConnectionState connecting(String connectionId) {
        return new ConnectionState(connectionId, Status.CONNECTING, null, Instant.now(), null, Capabilities.NONE);
    }
}
