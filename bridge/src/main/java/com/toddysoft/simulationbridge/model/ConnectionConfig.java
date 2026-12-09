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

package com.toddysoft.simulationbridge.model;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.Objects;
import java.util.UUID;

/**
 * A configured PLC4X connection. Immutable.
 *
 * @param id               generated, never reused
 * @param name             unique among connections, 1–64 characters
 * @param role             {@code plc} or {@code scene}
 * @param connectionString the PLC4X connection string
 * @param pollIntervalMs   1–60,000; default 50 for PLCs, the simulator's default for the scene (applied by
 *                         {@link Config}); used without subscriptions
 * @param runStateTag      scene only: tag showing whether the simulation runs (default: the simulator's, see
 *                         {@link SimulatorType#defaultRunStateTag()})
 * @param browse           whether to browse the connection (if the driver can)
 * @param browseQuery      the query passed to the driver when browsing (driver-specific; default {@code *})
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ConnectionConfig(String id, String name, Role role, String connectionString, Integer pollIntervalMs,
                               String runStateTag, Boolean browse, String browseQuery) {

    public static final int DEFAULT_PLC_POLL_MS = 50;
    public static final String DEFAULT_BROWSE_QUERY = "*";

    public ConnectionConfig {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(role, "role");
        if (pollIntervalMs == null && role == Role.PLC) {
            pollIntervalMs = DEFAULT_PLC_POLL_MS;
        }
        if (browse == null) {
            browse = Boolean.TRUE;
        }
        if (browseQuery == null) {
            browseQuery = DEFAULT_BROWSE_QUERY;
        }
    }

    /** A new connection with a generated id and the defaults. */
    public static ConnectionConfig create(String name, Role role, String connectionString) {
        return new ConnectionConfig(UUID.randomUUID().toString(), name, role, connectionString, null, null, null, null);
    }

    /** The scene connection with the simulator's defaults where it sets nothing itself. */
    ConnectionConfig withSceneDefaults(SimulatorType simulator) {
        if (pollIntervalMs != null && (runStateTag != null || simulator.defaultRunStateTag() == null)) {
            return this;
        }
        return new ConnectionConfig(id, name, role, connectionString,
            pollIntervalMs != null ? pollIntervalMs : simulator.defaultScenePollMs(),
            runStateTag != null ? runStateTag : simulator.defaultRunStateTag(), browse, browseQuery);
    }

    public ConnectionConfig withName(String newName) {
        return new ConnectionConfig(id, newName, role, connectionString, pollIntervalMs, runStateTag, browse, browseQuery);
    }

    public ConnectionConfig withConnectionString(String newConnectionString) {
        return new ConnectionConfig(id, name, role, newConnectionString, pollIntervalMs, runStateTag, browse, browseQuery);
    }

    public ConnectionConfig withPollIntervalMs(int newPollIntervalMs) {
        return new ConnectionConfig(id, name, role, connectionString, newPollIntervalMs, runStateTag, browse, browseQuery);
    }

    public ConnectionConfig withRunStateTag(String newRunStateTag) {
        return new ConnectionConfig(id, name, role, connectionString, pollIntervalMs, newRunStateTag, browse, browseQuery);
    }

    public ConnectionConfig withBrowse(boolean newBrowse, String newBrowseQuery) {
        return new ConnectionConfig(id, name, role, connectionString, pollIntervalMs, runStateTag, newBrowse, newBrowseQuery);
    }
}
