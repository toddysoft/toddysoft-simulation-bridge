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
import com.toddysoft.simulationbridge.engine.Measurement;
import com.toddysoft.simulationbridge.model.Config;
import com.toddysoft.simulationbridge.model.MappingConfig;
import com.toddysoft.simulationbridge.model.Role;
import com.toddysoft.simulationbridge.model.TagRef;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * {@code /api/measurement}: the latency of one round trip, scene → PLC → scene, chosen as two mappings (a
 * sensor of the scene mapped to a PLC, and a PLC output mapped to an actuator). Not stored; a restart ends it.
 */
final class MeasurementApi {

    private static final Logger LOGGER = LoggerFactory.getLogger(MeasurementApi.class);

    private final ConfigService config;
    private final Engine engine;

    MeasurementApi(ConfigService config, Engine engine) {
        this.config = config;
        this.engine = engine;
    }

    void register(Server server) {
        server.route("GET", "/api/measurement", request -> Response.ok(engine.measurement().summary()));
        server.route("POST", "/api/measurement", this::start);
        server.route("DELETE", "/api/measurement", request -> stop());
    }

    private Response start(Request request) throws Exception {
        JsonNode body = request.jsonTree();
        String sensor = ConnectionsApi.text(body, "sensorMappingId");
        String actuator = ConnectionsApi.text(body, "actuatorMappingId");
        Config current = config.current();
        MappingConfig in = mapping(current, sensor, "sensor");
        MappingConfig out = mapping(current, actuator, "actuator");
        if (!isScene(current, in.source()) || isScene(current, in.target())) {
            throw ApiError.badRequest("the mappings do not form a round trip: the sensor mapping must go from the "
                + "scene to a PLC");
        }
        if (isScene(current, out.source()) || !isScene(current, out.target())) {
            throw ApiError.badRequest("the mappings do not form a round trip: the actuator mapping must go from a "
                + "PLC to the scene");
        }
        engine.measurement().start(sensor, actuator);
        LOGGER.info("measurement started: {} → {}, then {} → {}", in.source().address(), in.target().address(),
            out.source().address(), out.target().address());
        return Response.ok(engine.measurement().summary());
    }

    private Response stop() {
        boolean wasRunning = engine.measurement().running();
        Measurement.Summary summary = engine.measurement().stop();
        if (wasRunning) {
            StringBuilder text = new StringBuilder();
            for (Measurement.Leg leg : summary.legs()) {
                text.append(String.format(java.util.Locale.ROOT, "; %s median %.2f ms, p95 %.2f ms, worst %.2f ms",
                    leg.name(), leg.medianMs(), leg.p95Ms(), leg.worstMs()));
            }
            String scene = engine.sceneStats().map(s -> "; scene polled every " + s.pollIntervalMs()
                + " ms, values changed every " + s.refreshIntervalMs() + " ms").orElse("");
            LOGGER.info("measurement stopped: {} round trip(s){}{}", summary.samples(), text, scene);
        }
        return Response.ok(summary);
    }

    private static MappingConfig mapping(Config current, String id, String what) {
        if (id == null || id.isBlank()) {
            throw ApiError.badRequest("the " + what + " mapping is missing");
        }
        return current.mapping(id).orElseThrow(() -> ApiError.badRequest("no mapping " + id));
    }

    private static boolean isScene(Config current, TagRef ref) {
        return current.connection(ref.connectionId()).map(c -> c.role() == Role.SCENE).orElse(false);
    }
}
