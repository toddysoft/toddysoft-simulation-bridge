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
import com.toddysoft.factoryio.bridge.config.Json;
import com.toddysoft.factoryio.bridge.engine.Engine;
import com.toddysoft.factoryio.bridge.model.Config;
import com.toddysoft.factoryio.bridge.model.ConfigValidator;
import com.toddysoft.factoryio.bridge.model.MappingConfig;
import com.toddysoft.factoryio.bridge.model.TagRef;
import com.toddysoft.factoryio.bridge.model.Transformation;
import com.toddysoft.factoryio.bridge.model.ValidationException;
import com.toddysoft.factoryio.bridge.state.StateStore;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** {@code /api/mappings}: create, change, delete, validate (contracts/http-api.md). */
final class MappingsApi {

    private final ConfigService config;
    private final Engine engine;
    private final StateStore state;

    MappingsApi(ConfigService config, Engine engine, StateStore state) {
        this.config = config;
        this.engine = engine;
        this.state = state;
    }

    void register(Server server) {
        server.route("POST", "/api/mappings", this::create);
        server.route("POST", "/api/mappings/validate", this::validate);
        server.route("PUT", "/api/mappings/{id}", this::edit);
        server.route("DELETE", "/api/mappings/{id}", this::delete);
    }

    private MappingConfig parse(JsonNode body, String id) {
        try {
            TagRef source = Json.MAPPER.treeToValue(require(body, "source"), TagRef.class);
            TagRef target = Json.MAPPER.treeToValue(require(body, "target"), TagRef.class);
            Boolean enabled = body.has("enabled") ? ConnectionsApi.bool(body, "enabled") : null;
            Transformation transformation = body.hasNonNull("transformation")
                ? Json.MAPPER.treeToValue(body.get("transformation"), Transformation.class) : null;
            return new MappingConfig(id, source, target, enabled, transformation);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw ApiError.badRequest("invalid mapping: " + e.getOriginalMessage());
        }
    }

    private static JsonNode require(JsonNode body, String field) {
        JsonNode node = body.get(field);
        if (node == null || !node.isObject()) {
            throw ApiError.badRequest("the mapping needs '" + field + "': {connectionId, address}");
        }
        return node;
    }

    private Response create(Request request) throws Exception {
        MappingConfig m = parse(request.jsonTree(), UUID.randomUUID().toString());
        config.change(current -> current.withMapping(m), candidate -> engine.check(candidate, m),
            "mapping added: " + describe(m));
        return Response.created(Views.mapping(m, state));
    }

    private Response edit(Request request) throws Exception {
        String id = request.path("id");
        MappingConfig old = config.current().mapping(id).orElseThrow(() -> ApiError.notFound("no mapping " + id));
        JsonNode body = request.jsonTree();
        MappingConfig m = old;
        if (body.has("enabled")) {
            m = m.withEnabled(Boolean.TRUE.equals(ConnectionsApi.bool(body, "enabled")));
        }
        if (body.has("transformation")) {
            try {
                m = m.withTransformation(body.get("transformation").isNull() ? null
                    : Json.MAPPER.treeToValue(body.get("transformation"), Transformation.class));
            } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
                throw ApiError.badRequest("invalid transformation: " + e.getOriginalMessage());
            }
        }
        MappingConfig changed = m;
        config.change(current -> current.withMapping(changed), candidate -> engine.check(candidate, changed),
            "mapping changed: " + describe(changed));
        return Response.ok(Views.mapping(changed, state));
    }

    private Response delete(Request request) throws Exception {
        String id = request.path("id");
        MappingConfig m = config.current().mapping(id).orElseThrow(() -> ApiError.notFound("no mapping " + id));
        config.change(current -> current.withoutMapping(id), null, "mapping deleted: " + describe(m));
        return Response.noContent();
    }

    /** Checks a would-be mapping (or a change of one, if it carries an id) without saving. */
    private Response validate(Request request) throws Exception {
        JsonNode body = request.jsonTree();
        String id = body.hasNonNull("id") ? body.get("id").asText() : UUID.randomUUID().toString();
        Map<String, Object> result = new LinkedHashMap<>();
        try {
            MappingConfig m = parse(body, id);
            Config candidate = config.current().withMapping(m);
            ConfigValidator.validate(candidate);
            engine.check(candidate, m);
            result.put("valid", true);
        } catch (ValidationException e) {
            result.put("valid", false);
            result.put("message", e.getMessage());
        }
        return Response.ok(result);
    }

    private String describe(MappingConfig m) {
        Config c = config.current();
        return name(c, m.source()) + " " + m.source().address() + " → " + name(c, m.target()) + " " + m.target().address();
    }

    private static String name(Config c, TagRef ref) {
        return c.connection(ref.connectionId()).map(x -> "'" + x.name() + "'").orElse(ref.connectionId());
    }
}
