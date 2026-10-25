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

package com.toddysoft.factoryio.bridge.web;

import com.toddysoft.factoryio.bridge.config.ConfigService;
import com.toddysoft.factoryio.bridge.state.StateStore;

/**
 * Pause and resume (spec US7). The paused flag is part of the configuration, so it survives a restart;
 * connections stay open and values keep updating while nothing is written.
 */
final class BridgeApi {

    private final ConfigService config;
    private final StateStore state;

    BridgeApi(ConfigService config, StateStore state) {
        this.config = config;
        this.state = state;
    }

    void register(Server server) {
        server.route("POST", "/api/bridge/pause", request -> set(true));
        server.route("POST", "/api/bridge/resume", request -> set(false));
    }

    private Response set(boolean paused) throws Exception {
        if (config.current().paused() != paused) {
            config.change(current -> current.withPaused(paused), null, paused ? "bridge paused" : "bridge resumed");
        }
        return Response.ok(state.bridge());
    }
}
