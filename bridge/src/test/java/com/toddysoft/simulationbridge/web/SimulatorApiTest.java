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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.toddysoft.simulationbridge.Bridge;
import com.toddysoft.simulationbridge.model.Config;
import com.toddysoft.simulationbridge.model.SimulatorType;
import com.toddysoft.simulationbridge.support.Await;
import com.toddysoft.simulationbridge.support.Fixtures;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Switching a configuration between Factory I/O and OIP: bridging stops, the scene side goes, the PLCs stay. */
class SimulatorApiTest {

    private static final String CONFIG = """
        {"version": 2, "simulator": "factory-io", "paused": false,
         "connections": [
           {"id": "c-scene", "name": "Scene", "role": "scene", "connectionString": "factory-io-web://127.0.0.1:1"},
           {"id": "c-a", "name": "A", "role": "plc", "connectionString": "memory://sw-a"},
           {"id": "c-b", "name": "B", "role": "plc", "connectionString": "memory://sw-b"}],
         "tags": [{"connectionId": "c-a", "address": "x:BOOL"}, {"connectionId": "c-b", "address": "y:BOOL"}],
         "mappings": [
           {"id": "m-scene", "source": {"connectionId": "c-a", "address": "x:BOOL"}, "target": {"connectionId": "c-scene", "address": "OUTPUT/BIT/0"}},
           {"id": "m-plcs", "source": {"connectionId": "c-a", "address": "x:BOOL"}, "target": {"connectionId": "c-b", "address": "y:BOOL"}}]}
        """;

    @TempDir
    Path dir;
    private Bridge bridge;
    private Fixtures.Api api;

    @BeforeEach
    void start() throws Exception {
        Files.writeString(dir.resolve("config.json"), CONFIG);
        bridge = Fixtures.startBridge(dir);
        api = new Fixtures.Api(bridge.uri());
    }

    @AfterEach
    void stop() {
        bridge.close();
    }

    @Test
    void asksBeforeDiscardingSceneMappings() throws Exception {
        HttpResponse<String> asked = api.put("/api/simulator", "{\"simulator\": \"oip\"}");
        assertEquals(409, asked.statusCode(), asked.body());
        assertTrue(asked.body().contains("m-scene") && !asked.body().contains("m-plcs"), asked.body());
        Config unchanged = bridge.engine().config();
        assertEquals(SimulatorType.FACTORY_IO, unchanged.simulator());
        assertFalse(unchanged.paused(), "nothing changes until confirmed");
    }

    @Test
    void switchesKeepingThePlcsAndStaysPaused() throws Exception {
        JsonNode answer = Await.json(api.put("/api/simulator", "{\"simulator\": \"oip\", \"discardSceneMappings\": true}"));
        assertEquals("oip", answer.get("simulator").asText());
        Config c = bridge.engine().config();
        assertEquals(SimulatorType.OIP, c.simulator());
        assertTrue(c.paused());
        assertTrue(c.scene().isEmpty(), "the Factory I/O scene connection goes");
        assertEquals(2, c.connections().size());
        assertEquals(2, c.tags().size(), "PLC tags stay");
        assertEquals(1, c.mappings().size());
        assertEquals("m-plcs", c.mappings().getFirst().id());
        assertTrue(c.watchdogOrDefault().enabled(), "OIP's watchdog default");
        assertTrue(Files.readString(dir.resolve("config.json")).contains("\"simulator\" : \"oip\""));

        HttpResponse<String> same = api.put("/api/simulator", "{\"simulator\": \"oip\"}");
        assertEquals(200, same.statusCode(), "switching to the same simulator changes nothing");
        assertEquals(c, bridge.engine().config());
    }

    @Test
    void refusesUnknownSimulators() throws Exception {
        HttpResponse<String> refused = api.put("/api/simulator", "{\"simulator\": \"plant-sim\"}");
        assertEquals(400, refused.statusCode(), refused.body());
    }
}
