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

import com.toddysoft.simulationbridge.config.ConfigService;
import com.toddysoft.simulationbridge.engine.Engine;
import com.toddysoft.simulationbridge.state.StateStore;

/** Registers all endpoints of the HTTP API on the server. */
public final class Api {

    private Api() {
    }

    /** @param auth the login check when remote access is enabled, else {@code null} */
    public static void register(Server server, ConfigService config, Engine engine, StateStore state, Auth auth) {
        if (auth != null) {
            server.authenticator(auth);
            new LoginApi(auth).register(server);
        }
        IoListApi ioListApi = new IoListApi(config, state);
        ioListApi.register(server);
        StateApi stateApi = new StateApi(config, engine, state, ioListApi);
        stateApi.register(server);
        new EventsApi(state, stateApi).register(server);
        new ConnectionsApi(config, state).register(server);
        new MappingsApi(config, engine, state).register(server);
        new TagsApi(config, engine, state).register(server);
        new ConfigApi(config, engine).register(server);
        new BridgeApi(config, state).register(server);
        new MeasurementApi(config, engine).register(server);
        new WatchdogApi(config).register(server);
        new SimulatorApi(config).register(server);
    }
}
