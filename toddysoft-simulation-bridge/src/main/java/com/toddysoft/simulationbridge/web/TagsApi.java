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
import com.toddysoft.simulationbridge.engine.Engine;
import com.toddysoft.simulationbridge.model.AddedTag;
import com.toddysoft.simulationbridge.model.ConnectionConfig;
import com.toddysoft.simulationbridge.model.Role;
import com.toddysoft.simulationbridge.model.TagRef;
import com.toddysoft.simulationbridge.scene.Simulator;
import com.toddysoft.simulationbridge.state.StateStore;

import java.util.Map;

/** Adding and removing tags by address, re-browsing, reading one value. */
final class TagsApi {

    private final ConfigService config;
    private final Engine engine;
    private final StateStore state;

    TagsApi(ConfigService config, Engine engine, StateStore state) {
        this.config = config;
        this.engine = engine;
        this.state = state;
    }

    void register(Server server) {
        server.route("POST", "/api/connections/{id}/tags", this::add);
        server.route("DELETE", "/api/connections/{id}/tags/{address}", this::remove);
        server.route("POST", "/api/connections/{id}/browse", this::browse);
        server.route("GET", "/api/connections/{id}/tags/{address}/value", this::value);
    }

    private ConnectionConfig connection(String id) {
        return config.current().connection(id).orElseThrow(() -> ApiError.notFound("no connection " + id));
    }

    private Response add(Request request) throws Exception {
        ConnectionConfig c = connection(request.path("id"));
        JsonNode body = request.jsonTree();
        String address = ConnectionsApi.text(body, "address");
        if (address == null || address.isBlank()) {
            throw ApiError.badRequest("the tag needs an address");
        }
        if (c.role() == Role.SCENE) {
            throw ApiError.badRequest(Simulator.of(config.current().simulator()).tagsHint()
                + " and cannot be added by address");
        }
        engine.checkAddress(c.id(), address);
        AddedTag tag = new AddedTag(c.id(), address.trim());
        config.change(current -> current.withTag(tag), null, "tag " + tag.address() + " added to '" + c.name() + "'");
        return Response.created(Map.of("connectionId", c.id(), "address", tag.address()));
    }

    private Response remove(Request request) throws Exception {
        ConnectionConfig c = connection(request.path("id"));
        TagRef ref = new TagRef(c.id(), request.path("address"));
        if (config.current().tags().stream().noneMatch(t -> t.ref().equals(ref))) {
            throw ApiError.notFound("no added tag " + ref.address() + " on '" + c.name() + "'");
        }
        boolean used = config.current().mappings().stream().anyMatch(m -> m.source().equals(ref) || m.target().equals(ref));
        if (used) {
            throw ApiError.conflict("tag " + ref.address() + " is used by a mapping; delete the mapping first");
        }
        config.change(current -> current.withoutTag(ref), null, "tag " + ref.address() + " removed from '" + c.name() + "'");
        return Response.noContent();
    }

    private Response browse(Request request) {
        ConnectionConfig c = connection(request.path("id"));
        if (c.role() == Role.SCENE && Simulator.of(config.current().simulator()).tags(config.current()).isPresent()) {
            throw ApiError.conflict("the scene's tags come from OIP's I/O list: import it again to refresh them");
        }
        engine.relist(c.id());
        return Response.noContent();
    }

    private Response value(Request request) throws Exception {
        ConnectionConfig c = connection(request.path("id"));
        Object value = engine.readOnce(new TagRef(c.id(), request.path("address")));
        return Response.ok(Map.of("address", request.path("address"), "value", value == null ? "" : value));
    }
}
