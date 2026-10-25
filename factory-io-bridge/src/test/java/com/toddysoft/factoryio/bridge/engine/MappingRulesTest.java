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

package com.toddysoft.factoryio.bridge.engine;

import com.fasterxml.jackson.databind.JsonNode;
import com.toddysoft.factoryio.bridge.Bridge;
import com.toddysoft.factoryio.bridge.support.Await;
import com.toddysoft.factoryio.bridge.support.Fixtures;
import com.toddysoft.factoryio.bridge.support.InMemoryDriver;
import com.toddysoft.factoryio.web.fake.FakeFactoryIo;
import org.apache.plc4x.java.api.types.PlcValueType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.http.HttpResponse;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Direction, fan-in and type rules when a mapping is created (spec FR-008, FR-009, FR-011). */
class MappingRulesTest {

    @TempDir
    Path dir;
    private FakeFactoryIo fake;
    private Bridge bridge;
    private Fixtures.Api api;
    private String scene;
    private String plc;

    @BeforeEach
    void start() throws Exception {
        InMemoryDriver.reset();
        InMemoryDriver.device("rules").define("a", PlcValueType.REAL).define("b", PlcValueType.REAL)
            .define("flag", PlcValueType.BOOL).define("text", PlcValueType.STRING);
        fake = FakeFactoryIo.start();
        bridge = Fixtures.startBridge(dir);
        api = new Fixtures.Api(bridge.uri());
        scene = Await.connection(api, "Scene", "scene", fake.connectionString("catalogue-refresh-ms=0"));
        plc = Await.connection(api, "PLC", "plc", "memory://rules");
        Await.connected(bridge, scene);
        Await.connected(bridge, plc);
    }

    @AfterEach
    void stop() {
        bridge.close();
        fake.close();
    }

    private void assertRefused(HttpResponse<String> response, int status, String messagePart) {
        assertEquals(status, response.statusCode(), response.body());
        String message = Await.json(response).get("message").asText();
        assertTrue(message.contains(messagePart), message);
    }

    @Test
    void notIntoASceneInput() throws Exception {
        assertRefused(Await.mapping(api, plc, "a:REAL", scene, "INPUT/FLOAT/0"), 400, "not writable");
    }

    @Test
    void notOutOfASceneOutput() throws Exception {
        assertRefused(Await.mapping(api, scene, "OUTPUT/FLOAT/0", plc, "a:REAL"), 400, "only be a target");
    }

    @Test
    void notWithinOneConnection() throws Exception {
        assertRefused(Await.mapping(api, plc, "a:REAL", plc, "b:REAL"), 400, "different connections");
    }

    @Test
    void oneSourcePerTarget() throws Exception {
        assertEquals(201, Await.mapping(api, scene, "INPUT/FLOAT/0", plc, "a:REAL").statusCode());
        assertRefused(Await.mapping(api, scene, "INPUT/FLOAT/1", plc, "a:REAL"), 409, "already has a source");
    }

    @Test
    void incompatibleTypes() throws Exception {
        assertRefused(Await.mapping(api, plc, "text:STRING", scene, "OUTPUT/BIT/0"), 400, "STRING");
        assertRefused(Await.mapping(api, plc, "flag:BOOL", scene, "OUTPUT/FLOAT/0"), 400, "BOOL");
    }

    @Test
    void unknownTags() throws Exception {
        assertRefused(Await.mapping(api, scene, "INPUT/FLOAT/99", plc, "a:REAL"), 400, "INPUT/FLOAT/99");
        assertRefused(Await.mapping(api, scene, "INPUT/FLOAT/0", "nope", "a:REAL"), 400, "connection");
    }

    @Test
    void fanOutIsAllowed() throws Exception {
        assertEquals(201, Await.mapping(api, scene, "INPUT/FLOAT/0", plc, "a:REAL").statusCode());
        assertEquals(201, Await.mapping(api, scene, "INPUT/FLOAT/0", plc, "b:REAL").statusCode());
        fake.setValue("Level meter", 6.5f);
        InMemoryDriver.Device device = InMemoryDriver.device("rules");
        Await.until("both targets", () -> Float.valueOf(6.5f).equals(device.object("a"))
            && Float.valueOf(6.5f).equals(device.object("b")));
    }

    @Test
    void validateWithoutSaving() throws Exception {
        HttpResponse<String> bad = api.post("/api/mappings/validate", "{\"source\":{\"connectionId\":\"" + plc
            + "\",\"address\":\"a:REAL\"},\"target\":{\"connectionId\":\"" + scene + "\",\"address\":\"INPUT/FLOAT/0\"}}");
        assertEquals(200, bad.statusCode(), bad.body());
        JsonNode result = Await.json(bad);
        assertFalse(result.get("valid").asBoolean());
        assertTrue(result.get("message").asText().contains("not writable"));
        HttpResponse<String> good = api.post("/api/mappings/validate", "{\"source\":{\"connectionId\":\"" + scene
            + "\",\"address\":\"INPUT/FLOAT/0\"},\"target\":{\"connectionId\":\"" + plc + "\",\"address\":\"a:REAL\"}}");
        assertTrue(Await.json(good).get("valid").asBoolean(), good.body());
        assertEquals(0, Await.json(api.get("/api/state")).get("mappings").size(), "nothing saved");
    }
}
