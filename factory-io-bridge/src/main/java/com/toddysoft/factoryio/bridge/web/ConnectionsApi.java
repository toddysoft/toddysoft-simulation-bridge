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

import com.fasterxml.jackson.databind.JsonNode;
import com.toddysoft.factoryio.bridge.config.ConfigService;
import com.toddysoft.factoryio.bridge.model.Config;
import com.toddysoft.factoryio.bridge.model.ConnectionConfig;
import com.toddysoft.factoryio.bridge.model.MappingConfig;
import com.toddysoft.factoryio.bridge.model.Role;
import com.toddysoft.factoryio.bridge.state.StateStore;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** {@code /api/connections}: create, edit, delete (contracts/http-api.md). */
final class ConnectionsApi {

    private final ConfigService config;
    private final StateStore state;

    ConnectionsApi(ConfigService config, StateStore state) {
        this.config = config;
        this.state = state;
    }

    void register(Server server) {
        server.route("POST", "/api/connections", this::create);
        server.route("PUT", "/api/connections/{id}", this::edit);
        server.route("DELETE", "/api/connections/{id}", this::delete);
    }

    private Response create(Request request) throws Exception {
        JsonNode body = request.jsonTree();
        Role role;
        try {
            role = Role.of(text(body, "role"));
        } catch (IllegalArgumentException e) {
            throw ApiError.badRequest(e.getMessage());
        }
        ConnectionConfig c = new ConnectionConfig(UUID.randomUUID().toString(), text(body, "name"), role,
            text(body, "connectionString"), integer(body, "pollIntervalMs"), text(body, "runStateTag"),
            bool(body, "browse"), text(body, "browseQuery"));
        config.change(current -> current.withConnection(c), null, "connection '" + c.name() + "' added ("
            + Secrets.mask(c.connectionString()) + ")");
        return Response.created(Views.connection(c, state));
    }

    private Response edit(Request request) throws Exception {
        String id = request.path("id");
        ConnectionConfig old = config.current().connection(id)
            .orElseThrow(() -> ApiError.notFound("no connection " + id));
        JsonNode body = request.jsonTree();
        String connectionString = body.has("connectionString")
            ? Secrets.unmask(text(body, "connectionString"), old.connectionString()) : old.connectionString();
        ConnectionConfig c = new ConnectionConfig(id,
            body.has("name") ? text(body, "name") : old.name(), old.role(), connectionString,
            body.has("pollIntervalMs") ? integer(body, "pollIntervalMs") : old.pollIntervalMs(),
            body.has("runStateTag") ? text(body, "runStateTag") : old.runStateTag(),
            body.has("browse") ? bool(body, "browse") : old.browse(),
            body.has("browseQuery") ? text(body, "browseQuery") : old.browseQuery());
        config.change(current -> current.withConnection(c), null, "connection '" + c.name() + "' changed");
        return Response.ok(Views.connection(c, state));
    }

    private Response delete(Request request) throws Exception {
        String id = request.path("id");
        Config current = config.current();
        ConnectionConfig c = current.connection(id).orElseThrow(() -> ApiError.notFound("no connection " + id));
        List<MappingConfig> mappings = current.mappingsOf(id);
        if (!mappings.isEmpty() && !"true".equals(request.query("confirm"))) {
            throw new ApiError(409, "confirm", "deleting '" + c.name() + "' also deletes " + mappings.size()
                + " mapping(s); repeat with ?confirm=true",
                Map.of("mappings", mappings.stream().map(m -> Map.of("id", m.id(), "source", m.source(),
                    "target", m.target())).toList()));
        }
        config.change(cfg -> cfg.withoutConnection(id), null, "connection '" + c.name() + "' deleted with "
            + mappings.size() + " mapping(s)");
        return Response.noContent();
    }

    static String text(JsonNode body, String field) {
        JsonNode node = body.get(field);
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isTextual()) {
            throw ApiError.badRequest("'" + field + "' must be text");
        }
        return node.asText();
    }

    static Integer integer(JsonNode body, String field) {
        JsonNode node = body.get(field);
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.canConvertToInt() || !node.isIntegralNumber()) {
            throw ApiError.badRequest("'" + field + "' must be a whole number");
        }
        return node.asInt();
    }

    static Boolean bool(JsonNode body, String field) {
        JsonNode node = body.get(field);
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isBoolean()) {
            throw ApiError.badRequest("'" + field + "' must be true or false");
        }
        return node.asBoolean();
    }
}
