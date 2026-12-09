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
import com.toddysoft.simulationbridge.Bridge;
import com.toddysoft.simulationbridge.support.Await;
import com.toddysoft.simulationbridge.support.Fixtures;
import com.toddysoft.simulationbridge.support.InMemoryDriver;
import com.toddysoft.simulationbridge.factoryio.driver.web.fake.FakeFactoryIo;
import org.apache.plc4x.java.api.types.PlcValueType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The connections, tags, mappings, drivers and state endpoints of the HTTP API. */
class ApiConnectionsMappingsTest {

    @TempDir
    Path dir;
    private FakeFactoryIo fake;
    private Bridge bridge;
    private Fixtures.Api api;

    @BeforeEach
    void start() throws Exception {
        InMemoryDriver.reset();
        InMemoryDriver.device("api").define("a", PlcValueType.REAL);
        fake = FakeFactoryIo.start();
        bridge = Fixtures.startBridge(dir);
        api = new Fixtures.Api(bridge.uri());
    }

    @AfterEach
    void stop() {
        bridge.close();
        fake.close();
    }

    @Test
    void drivers() throws Exception {
        JsonNode drivers = Await.json(api.get("/api/drivers"));
        assertTrue(drivers.toString().contains("\"memory\""), drivers.toString());
        assertTrue(drivers.toString().contains("\"factory-io-web\""), drivers.toString());
    }

    @Test
    void connectionLifecycle() throws Exception {
        HttpResponse<String> created = api.post("/api/connections",
            "{\"name\":\"PLC\",\"role\":\"plc\",\"connectionString\":\"memory://api\"}");
        assertEquals(201, created.statusCode(), created.body());
        JsonNode c = Await.json(created);
        String id = c.get("id").asText();
        assertEquals(50, c.get("pollIntervalMs").asInt());
        assertTrue(Files.readString(dir.resolve("config.json")).contains(id), "stored before answering");
        Await.connected(bridge, id);

        HttpResponse<String> edited = api.put("/api/connections/" + id, "{\"name\":\"PLC A\",\"pollIntervalMs\":20}");
        assertEquals(200, edited.statusCode(), edited.body());
        assertEquals("PLC A", Await.json(edited).get("name").asText());
        assertEquals(20, Await.json(edited).get("pollIntervalMs").asInt());

        JsonNode state = Await.json(api.get("/api/state"));
        JsonNode first = state.get("connections").get(0);
        assertEquals("PLC A", first.get("name").asText());
        assertEquals("CONNECTED", first.get("state").get("status").asText());
        assertTrue(first.get("state").get("capabilities").get("browse").asBoolean());

        JsonNode tags = Await.json(api.get("/api/connections/" + id + "/tags"));
        assertEquals("a:REAL", tags.get("tags").get(0).get("address").asText());
        assertEquals(1, tags.get("total").asInt());

        assertEquals(204, api.delete("/api/connections/" + id + "?confirm=true").statusCode());
        assertEquals(0, Await.json(api.get("/api/state")).get("connections").size());
        assertEquals(404, api.delete("/api/connections/" + id + "?confirm=true").statusCode());
    }

    @Test
    void validationErrors() throws Exception {
        assertEquals(400, api.post("/api/connections", "{\"name\":\"\",\"role\":\"plc\",\"connectionString\":\"memory://x\"}")
            .statusCode());
        assertEquals(400, api.post("/api/connections", "{\"name\":\"X\",\"role\":\"robot\",\"connectionString\":\"memory://x\"}")
            .statusCode());
        assertEquals(400, api.post("/api/connections", "not json").statusCode());
        Await.connection(api, "X", "plc", "memory://x");
        HttpResponse<String> duplicate = api.post("/api/connections", "{\"name\":\"X\",\"role\":\"plc\",\"connectionString\":\"memory://y\"}");
        assertEquals(409, duplicate.statusCode());
        assertTrue(Await.json(duplicate).get("message").asText().contains("unique"));
        Await.connection(api, "Scene", "scene", fake.connectionString());
        assertEquals(409, api.post("/api/connections",
            "{\"name\":\"Scene 2\",\"role\":\"scene\",\"connectionString\":\"" + fake.connectionString() + "\"}").statusCode());
    }

    @Test
    void deletingAConnectionWithMappingsNeedsConfirmation() throws Exception {
        String scene = Await.connection(api, "Scene", "scene", fake.connectionString("catalogue-refresh-ms=0"));
        String plc = Await.connection(api, "PLC", "plc", "memory://api");
        Await.connected(bridge, scene);
        Await.connected(bridge, plc);
        String mapping = Await.json(Await.mapping(api, scene, "INPUT/FLOAT/0", plc, "a:REAL")).get("id").asText();
        HttpResponse<String> refused = api.delete("/api/connections/" + plc);
        assertEquals(409, refused.statusCode(), refused.body());
        assertTrue(refused.body().contains(mapping), refused.body());
        assertEquals(204, api.delete("/api/connections/" + plc + "?confirm=true").statusCode());
        assertEquals(0, Await.json(api.get("/api/state")).get("mappings").size());
    }

    @Test
    void secretsAreMasked() throws Exception {
        String id = Await.connection(api, "Secret", "plc", "memory://api?password=hunter2&poll-ms=5");
        JsonNode state = Await.json(api.get("/api/state"));
        String cs = state.get("connections").get(0).get("connectionString").asText();
        assertFalse(cs.contains("hunter2"), cs);
        assertTrue(cs.contains("password=***"), cs);
        // A PUT with the masked value keeps the stored secret.
        HttpResponse<String> edited = api.put("/api/connections/" + id,
            "{\"connectionString\":\"memory://api?password=***&poll-ms=6\"}");
        assertEquals(200, edited.statusCode(), edited.body());
        String stored = Files.readString(dir.resolve("config.json"));
        assertTrue(stored.contains("password=hunter2&poll-ms=6"), stored);
        assertFalse(edited.body().contains("hunter2"));
    }

    @Test
    void mappingsInTheState() throws Exception {
        String scene = Await.connection(api, "Scene", "scene", fake.connectionString("catalogue-refresh-ms=0"));
        String plc = Await.connection(api, "PLC", "plc", "memory://api");
        Await.connected(bridge, scene);
        Await.connected(bridge, plc);
        fake.setValue("Level meter", 1.5f);
        HttpResponse<String> created = Await.mapping(api, scene, "INPUT/FLOAT/0", plc, "a:REAL");
        assertEquals(201, created.statusCode(), created.body());
        String id = Await.json(created).get("id").asText();
        Await.until("transferred", () -> "OK".equals(Await.mappingStatus(bridge, id)));
        JsonNode mapping = Await.json(api.get("/api/state")).get("mappings").get(0);
        assertEquals(id, mapping.get("id").asText());
        assertEquals("OK", mapping.get("state").get("status").asText());
        assertEquals(1.5, mapping.get("state").get("sourceValue").asDouble());
        assertEquals(1.5, mapping.get("state").get("targetValue").asDouble());
        assertEquals(404, api.delete("/api/mappings/nope").statusCode());
    }

    @Test
    void connectionStringsPlc4xCannotParseAreRefused() throws Exception {
        for (String bad : new String[] {"factory-io-shm://", "s7://", "no protocol", "memory://cf a"}) {
            HttpResponse<String> response = api.post("/api/connections",
                "{\"name\":\"X\",\"role\":\"plc\",\"connectionString\":\"" + bad + "\"}");
            assertEquals(400, response.statusCode(), bad + ": " + response.body());
            assertTrue(response.body().contains("connection string"), response.body());
            if (bad.endsWith("://")) {
                assertTrue(response.body().contains("nothing follows '//'"), response.body());
            }
        }
        HttpResponse<String> secret = api.post("/api/connections",
            "{\"name\":\"X\",\"role\":\"plc\",\"connectionString\":\"memory://u:hunter2@x?a b\"}");
        assertEquals(400, secret.statusCode(), secret.body());
        assertFalse(secret.body().contains("hunter2"), secret.body());
        for (String good : new String[] {"factory-io-shm://localhost", "simulated:plc1", "opcua:tcp://10.0.0.1:4840",
            "factory-io-web://10.211.55.8?allow-insecure=true"}) {
            HttpResponse<String> response = api.post("/api/connections",
                "{\"name\":\"" + good.hashCode() + "\",\"role\":\"plc\",\"connectionString\":\"" + good + "\"}");
            assertEquals(201, response.statusCode(), good + ": " + response.body());
        }
    }
}
