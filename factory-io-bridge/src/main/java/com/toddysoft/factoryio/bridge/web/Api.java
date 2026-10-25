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
import com.toddysoft.factoryio.bridge.engine.Engine;
import com.toddysoft.factoryio.bridge.state.StateStore;

/** Registers all API endpoints of contracts/http-api.md on the server. */
public final class Api {

    private Api() {
    }

    /** @param auth the login check when remote access is enabled, else {@code null} */
    public static void register(Server server, ConfigService config, Engine engine, StateStore state, Auth auth) {
        if (auth != null) {
            server.authenticator(auth);
            new LoginApi(auth).register(server);
        }
        StateApi stateApi = new StateApi(config, engine, state);
        stateApi.register(server);
        new EventsApi(state, stateApi).register(server);
        new ConnectionsApi(config, state).register(server);
        new MappingsApi(config, engine, state).register(server);
        new TagsApi(config, engine, state).register(server);
        new ConfigApi(config, engine).register(server);
        new BridgeApi(config, state).register(server);
    }
}
