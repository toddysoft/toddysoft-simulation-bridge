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

import com.toddysoft.factoryio.bridge.model.ConnectionConfig;
import com.toddysoft.factoryio.bridge.model.MappingConfig;
import com.toddysoft.factoryio.bridge.state.ConnectionState;
import com.toddysoft.factoryio.bridge.state.MappingState;
import com.toddysoft.factoryio.bridge.state.StateStore;

import java.util.LinkedHashMap;
import java.util.Map;

/** The JSON shapes of connections and mappings in API answers: configuration (secrets masked) plus state. */
final class Views {

    private Views() {
    }

    static Map<String, Object> connection(ConnectionConfig c, StateStore state) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", c.id());
        view.put("name", c.name());
        view.put("role", c.role());
        view.put("connectionString", Secrets.mask(c.connectionString()));
        view.put("pollIntervalMs", c.pollIntervalMs());
        if (c.runStateTag() != null) {
            view.put("runStateTag", c.runStateTag());
        }
        view.put("browse", c.browse());
        view.put("browseQuery", c.browseQuery());
        view.put("state", state.connection(c.id()).orElse(ConnectionState.connecting(c.id())));
        view.put("tagCount", state.tags(c.id()).size());
        return view;
    }

    static Map<String, Object> mapping(MappingConfig m, StateStore state) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", m.id());
        view.put("source", m.source());
        view.put("target", m.target());
        view.put("enabled", m.enabled());
        if (m.transformation() != null) {
            view.put("transformation", m.transformation());
        }
        view.put("state", state.mapping(m.id()).orElse(MappingState.waiting(m.id())));
        return view;
    }
}
