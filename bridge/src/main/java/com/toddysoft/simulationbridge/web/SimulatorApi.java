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
import com.toddysoft.simulationbridge.model.ConnectionConfig;
import com.toddysoft.simulationbridge.model.MappingConfig;
import com.toddysoft.simulationbridge.model.SimulatorType;
import java.util.List;
import java.util.Map;

/**
 * {@code PUT /api/simulator}: which simulator the configuration drives. Switching stops bridging (the
 * bridge stays paused until resumed) and removes the scene side: the scene connection, its mappings and an
 * imported I/O list; PLC connections, their tags and PLC-to-PLC mappings stay. Mappings to the scene are
 * only discarded when the request says so; otherwise the answer lists them (409) and nothing changes.
 */
final class SimulatorApi {

    private final ConfigService config;

    SimulatorApi(ConfigService config) {
        this.config = config;
    }

    void register(Server server) {
        server.route("PUT", "/api/simulator", this::set);
    }

    private Response set(Request request) throws Exception {
        JsonNode body = request.jsonTree();
        SimulatorType target;
        try {
            target = SimulatorType.of(ConnectionsApi.text(body, "simulator"));
        } catch (IllegalArgumentException e) {
            throw ApiError.badRequest(e.getMessage());
        }
        boolean discard = body.has("discardSceneMappings") && body.get("discardSceneMappings").asBoolean();
        Config current = config.current();
        if (current.simulator() == target) {
            return Response.ok(Map.of("simulator", target));
        }
        List<MappingConfig> sceneMappings = sceneMappings(current);
        if (!sceneMappings.isEmpty() && !discard) {
            throw new ApiError(409, "confirm", "switching to " + target.displayName() + " removes " + sceneMappings.size()
                + " mapping(s) to the scene; repeat with discardSceneMappings", Map.of("mappings", sceneMappings));
        }
        config.change(c -> {
            Config next = c.withPaused(true).withSimulator(target).withIoList(null).withWatchdog(null);
            return c.scene().map(scene -> next.withoutConnection(scene.id())).orElse(next);
        }, null, "simulator switched to " + target.displayName() + " (bridging paused, " + sceneMappings.size()
            + " scene mapping(s) removed)");
        return Response.ok(Map.of("simulator", target));
    }

    private static List<MappingConfig> sceneMappings(Config c) {
        String scene = c.scene().map(ConnectionConfig::id).orElse(null);
        return scene == null ? List.of() : c.mappingsOf(scene);
    }
}
