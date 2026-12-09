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

/**
 * The watchdog setting: when on, the scene actuators a stale PLC drives are switched off.
 *
 * @param enabled   whether the watchdog acts
 * @param timeoutMs how long a PLC may stay silent before it counts as stale (default 1000, 200–60000)
 */
public record Watchdog(boolean enabled, Integer timeoutMs) {

    public static final int DEFAULT_TIMEOUT_MS = 1000;
    public static final int MIN_TIMEOUT_MS = 200;
    public static final int MAX_TIMEOUT_MS = 60_000;

    public Watchdog {
        if (timeoutMs == null) {
            timeoutMs = DEFAULT_TIMEOUT_MS;
        }
    }

    /** The watchdog a configuration of the simulator has when it does not say. */
    public static Watchdog defaultFor(SimulatorType simulator) {
        return new Watchdog(simulator.watchdogDefault(), DEFAULT_TIMEOUT_MS);
    }
}
