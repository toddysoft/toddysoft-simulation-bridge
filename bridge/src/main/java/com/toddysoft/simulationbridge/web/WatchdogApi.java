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

package com.toddysoft.simulationbridge.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.toddysoft.simulationbridge.config.ConfigService;
import com.toddysoft.simulationbridge.model.Config;
import com.toddysoft.simulationbridge.model.Watchdog;

/**
 * {@code PUT /api/watchdog}: whether a stale PLC's scene actuators are switched off, and after how long. Part
 * of the configuration.
 */
final class WatchdogApi {

    private final ConfigService config;

    WatchdogApi(ConfigService config) {
        this.config = config;
    }

    void register(Server server) {
        server.route("PUT", "/api/watchdog", this::set);
    }

    private Response set(Request request) throws Exception {
        JsonNode body = request.jsonTree();
        Watchdog current = config.current().watchdogOrDefault();
        boolean enabled = body.has("enabled") ? body.get("enabled").asBoolean() : current.enabled();
        int timeoutMs = body.has("timeoutMs") ? body.get("timeoutMs").asInt() : current.timeoutMs();
        Watchdog next = new Watchdog(enabled, timeoutMs);
        Config changed = config.change(c -> c.withWatchdog(next), null, "watchdog " + (enabled ? "on" : "off")
            + ", " + timeoutMs + " ms");
        return Response.ok(changed.watchdogOrDefault());
    }
}
