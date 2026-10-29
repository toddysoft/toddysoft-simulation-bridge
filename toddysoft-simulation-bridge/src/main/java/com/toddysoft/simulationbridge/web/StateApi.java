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
import com.toddysoft.simulationbridge.model.Config;
import com.toddysoft.simulationbridge.scene.Simulator;
import com.toddysoft.simulationbridge.state.StateStore;
import com.toddysoft.simulationbridge.state.TagInfo;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** {@code /api/state}, {@code /api/drivers} and the tag list. */
final class StateApi {

    private final ConfigService config;
    private final Engine engine;
    private final StateStore state;

    private final IoListApi ioList;

    StateApi(ConfigService config, Engine engine, StateStore state, IoListApi ioList) {
        this.config = config;
        this.engine = engine;
        this.state = state;
        this.ioList = ioList;
    }

    void register(Server server) {
        server.route("GET", "/api/state", request -> Response.ok(snapshot()));
        server.route("GET", "/api/drivers", request -> Response.ok(Map.of("protocols", engine.drivers().protocols())));
        server.route("GET", "/api/connections/{id}/tags", this::tags);
    }

    Map<String, Object> snapshot() {
        Config c = config.current();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("bridge", state.bridge());
        Simulator simulator = Simulator.of(c.simulator());
        body.put("simulator", c.simulator());
        Map<String, Object> scene = new LinkedHashMap<>();
        scene.put("actions", simulator.actions());
        scene.put("limits", simulator.limits());
        scene.put("connectionHint", simulator.connectionHint());
        scene.put("stats", engine.sceneStats().orElse(null));
        body.put("scene", scene);
        body.put("ioList", ioList.summary(c));
        body.put("measurement", engine.measurement().summary());
        body.put("connections", c.connections().stream().map(x -> Views.connection(x, state)).toList());
        body.put("mappings", c.mappings().stream().map(m -> Views.mapping(m, state)).toList());
        body.put("tagValues", state.tagValues());
        return body;
    }

    private Response tags(Request request) {
        String id = request.path("id");
        config.current().connection(id).orElseThrow(() -> ApiError.notFound("no connection " + id));
        String query = request.query("query", "").toLowerCase(Locale.ROOT);
        int offset = parse(request.query("offset"), 0);
        int limit = parse(request.query("limit"), 500);
        List<TagInfo> matching = state.tags(id).stream()
            .filter(t -> query.isEmpty() || t.address().toLowerCase(Locale.ROOT).contains(query)
                || (t.name() != null && t.name().toLowerCase(Locale.ROOT).contains(query)))
            .toList();
        List<TagInfo> page = matching.subList(Math.min(offset, matching.size()), Math.min(offset + limit, matching.size()));
        return Response.ok(Map.of("tags", page, "total", matching.size(), "offset", offset));
    }

    private static int parse(String value, int fallback) {
        if (value == null || value.isEmpty()) {
            return fallback;
        }
        try {
            return Math.max(0, Integer.parseInt(value));
        } catch (NumberFormatException e) {
            throw ApiError.badRequest("not a number: " + value);
        }
    }
}
