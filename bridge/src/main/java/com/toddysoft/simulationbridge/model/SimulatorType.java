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

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * The simulator a configuration drives, chosen explicitly (never detected), with the defaults of its scene
 * connection and of the watchdog.
 */
public enum SimulatorType {

    FACTORY_IO("factory-io", "Factory I/O", 17, "INPUT/BIT/496", false),
    OIP("oip", "Open Industry Project", 5, null, true);

    /** The poll interval range of an OIP scene: OIP's Modbus server is polled fast, but not without pause. */
    public static final int OIP_MIN_POLL_MS = 2;
    public static final int OIP_MAX_POLL_MS = 100;

    private final String json;
    private final String displayName;
    private final int defaultScenePollMs;
    private final String defaultRunStateTag;
    private final boolean watchdogDefault;

    SimulatorType(String json, String displayName, int defaultScenePollMs, String defaultRunStateTag,
                  boolean watchdogDefault) {
        this.json = json;
        this.displayName = displayName;
        this.defaultScenePollMs = defaultScenePollMs;
        this.defaultRunStateTag = defaultRunStateTag;
        this.watchdogDefault = watchdogDefault;
    }

    @JsonValue
    public String json() {
        return json;
    }

    @JsonCreator
    public static SimulatorType of(String value) {
        for (SimulatorType type : values()) {
            if (type.json.equals(value)) {
                return type;
            }
        }
        throw new IllegalArgumentException("unknown simulator '" + value + "', expected factory-io or oip");
    }

    /** The simulator's name for people. */
    public String displayName() {
        return displayName;
    }

    /** Poll interval of a scene connection that does not set one. */
    public int defaultScenePollMs() {
        return defaultScenePollMs;
    }

    /** Tag showing whether the simulation runs, or {@code null} if the simulator has none. */
    public String defaultRunStateTag() {
        return defaultRunStateTag;
    }

    /** Whether the watchdog is on in a configuration that does not say. */
    public boolean watchdogDefault() {
        return watchdogDefault;
    }
}
