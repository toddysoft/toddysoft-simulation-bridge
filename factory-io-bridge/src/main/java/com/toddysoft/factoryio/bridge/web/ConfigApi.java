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

import com.toddysoft.factoryio.bridge.config.ConfigException;
import com.toddysoft.factoryio.bridge.config.ConfigService;
import com.toddysoft.factoryio.bridge.config.ConfigStore;
import com.toddysoft.factoryio.bridge.config.Json;
import com.toddysoft.factoryio.bridge.engine.Engine;
import com.toddysoft.factoryio.bridge.model.Config;
import com.toddysoft.factoryio.bridge.model.ConnectionConfig;
import com.toddysoft.factoryio.bridge.model.MappingConfig;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Export and import of {@code config.json} (contracts/http-api.md, FR-004, FR-022). The export is the
 * only response that carries connection-string secrets; an import with a masked secret keeps the one
 * stored for the connection with the same id.
 */
final class ConfigApi {

    private final ConfigService config;
    private final Engine engine;

    ConfigApi(ConfigService config, Engine engine) {
        this.config = config;
        this.engine = engine;
    }

    void register(Server server) {
        server.route("GET", "/api/config", this::export);
        server.route("PUT", "/api/config", this::importConfig);
    }

    private Response export(Request request) throws Exception {
        return Response.download(Json.MAPPER.writeValueAsBytes(config.current()), "application/json; charset=utf-8",
            ConfigStore.FILE_NAME);
    }

    private Response importConfig(Request request) throws Exception {
        Config parsed;
        try {
            parsed = ConfigStore.parse(request.body(), "the imported configuration");
        } catch (ConfigException e) {
            throw ApiError.badRequest(e.getMessage());
        }
        Map<String, ConnectionConfig> stored = new HashMap<>();
        for (ConnectionConfig c : config.current().connections()) {
            stored.put(c.id(), c);
        }
        List<ConnectionConfig> connections = parsed.connections().stream().map(c -> {
            ConnectionConfig old = stored.get(c.id());
            return old == null ? c : c.withConnectionString(Secrets.unmask(c.connectionString(), old.connectionString()));
        }).toList();
        Config next = new Config(parsed.version(), parsed.paused(), connections, parsed.tags(), parsed.mappings());
        config.replace(next, candidate -> {
            for (MappingConfig m : candidate.mappings()) {
                engine.check(candidate, m);
            }
        }, "imported (" + next.connections().size() + " connection(s), " + next.mappings().size() + " mapping(s))");
        return Response.ok(Map.of("connections", next.connections().size(), "tags", next.tags().size(),
            "mappings", next.mappings().size()));
    }
}
