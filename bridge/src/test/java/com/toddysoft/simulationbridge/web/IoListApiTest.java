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
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.toddysoft.simulationbridge.Bridge;
import com.toddysoft.simulationbridge.support.Await;
import com.toddysoft.simulationbridge.support.EventStream;
import com.toddysoft.simulationbridge.support.Fixtures;
import com.toddysoft.simulationbridge.support.InMemoryDriver;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import org.apache.plc4x.java.api.types.PlcValueType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Importing OIP's I/O list through the API, again after it changed, and what is kept across restarts. */
class IoListApiTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String LIST = """
        Tag,Address,Type,Direction,Modbus point,Device
        Eye1,%IX0.0,BOOL,Input,Discrete input 0,DiffuseSensor1.Output
        Eye2,%IX0.1,BOOL,Input,Discrete input 1,DiffuseSensor2.Output
        Conveyor1,%QX0.0,BOOL,Output,Coil 0,BeltConveyor1.Running
        Counter,%MW10,INT,Input,,Counter1.Value
        """;

    private static final String OIP_CONFIG = """
        {"version": 2, "simulator": "oip", "paused": false,
         "connections": [
           {"id": "c-scene", "name": "OIP", "role": "scene", "connectionString": "modbus-tcp://127.0.0.1:1", "pollIntervalMs": 5},
           {"id": "c-plc", "name": "PLC", "role": "plc", "connectionString": "memory://io-list-plc"}],
         "tags": [{"connectionId": "c-plc", "address": "eye2:BOOL"}], "mappings": []}
        """;

    @TempDir
    Path dir;
    private Path data;
    private Path csv;
    private Bridge bridge;
    private Fixtures.Api api;

    @BeforeEach
    void start() throws Exception {
        InMemoryDriver.reset();
        InMemoryDriver.device("io-list-plc").define("eye2", PlcValueType.BOOL);
        data = Files.createDirectories(dir.resolve("data"));
        csv = dir.resolve("line1-io.csv");
        Files.writeString(csv, LIST);
        Files.writeString(data.resolve("config.json"), OIP_CONFIG);
        bridge = Fixtures.startBridge(data);
        api = new Fixtures.Api(bridge.uri());
    }

    @AfterEach
    void stop() {
        bridge.close();
    }

    @Test
    void importsFromAPathAndKeepsItAcrossARestart() throws Exception {
        try (EventStream events = new EventStream(bridge.uri())) {
            JsonNode answer = ok(api.post("/api/io-list", json(Map.of("path", csv.toString()))));
            assertEquals(3, answer.get("tags").asInt());
            assertEquals(5, answer.get("rejected").get(0).get("line").asInt());
            assertTrue(answer.get("rejected").get(0).get("reason").asText().contains("memory"));
            events.await("ioList", Duration.ofSeconds(5));
        }
        assertTrue(Files.readString(data.resolve("config.json")).contains("\"Conveyor1\""), "stored before answering");
        JsonNode list = Await.json(api.get("/api/state")).get("ioList");
        assertEquals(csv.toString(), list.get("path").asText());
        assertEquals(3, list.get("tags").asInt());
        Await.until("tags listed", () -> bridge.state().tags("c-scene").size() == 3);

        bridge.close();
        bridge = Fixtures.startBridge(data);
        Await.until("tags listed after the restart", () -> bridge.state().tags("c-scene").size() == 3);
    }

    @Test
    void importsAnUploadThatCannotBeReimportedFromDisk() throws Exception {
        HttpResponse<String> response = api.client().send(HttpRequest.newBuilder(bridge.uri().resolve("/api/io-list"))
            .header("X-Bridge-Request", "1").header("Content-Type", "text/csv").header("X-File-Name", "C:\\export\\io.csv")
            .POST(HttpRequest.BodyPublishers.ofString(LIST)).build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(3, ok(response).get("tags").asInt());
        assertEquals("io.csv", Await.json(api.get("/api/state")).get("ioList").get("path").asText());
        HttpResponse<String> reimport = api.post("/api/io-list/reimport", null);
        assertEquals(409, reimport.statusCode(), reimport.body());
    }

    @Test
    void refusesWhatIsNoIoListAndKeepsTheTags() throws Exception {
        ok(api.post("/api/io-list", json(Map.of("path", csv.toString()))));
        Path other = dir.resolve("other.csv");
        Files.writeString(other, "Name,Where\nEye1,%IX0.0\n");
        HttpResponse<String> refused = api.post("/api/io-list", json(Map.of("path", other.toString())));
        assertEquals(400, refused.statusCode(), refused.body());
        assertTrue(refused.body().contains("unchanged"), refused.body());
        assertEquals(3, Await.json(api.get("/api/state")).get("ioList").get("tags").asInt());
        assertEquals(400, api.post("/api/io-list", json(Map.of("path", "relative/io.csv"))).statusCode());
        assertEquals(404, api.post("/api/io-list", json(Map.of("path", dir.resolve("missing.csv").toString())))
            .statusCode());
    }

    @Test
    void reimportsAChangedFileAndKeepsTheMappings() throws Exception {
        ok(api.post("/api/io-list", json(Map.of("path", csv.toString()))));
        Await.until("tags listed", () -> bridge.state().tags("c-scene").size() == 3);
        HttpResponse<String> created = Await.mapping(api, "c-scene", "%IX0.1", "c-plc", "eye2:BOOL");
        assertEquals(201, created.statusCode(), created.body());

        Files.writeString(csv, LIST.replace("Eye1,%IX0.0", "Eye1,%IX0.5").replace("Eye2,%IX0.1,BOOL,Input,Discrete input 1,DiffuseSensor2.Output\n", ""));
        Await.until("change noticed", () -> {
            try {
                return Await.json(api.get("/api/state")).get("ioList").get("changedOnDisk").asBoolean();
            } catch (Exception e) {
                return false;
            }
        }, Duration.ofSeconds(10));

        JsonNode answer = ok(api.post("/api/io-list/reimport", null));
        assertEquals(1, answer.get("markers").get("addressChanged").asInt());
        assertEquals(1, answer.get("markers").get("removed").asInt());
        assertTrue(Files.readString(data.resolve("config.json")).contains("\"%IX0.1\""), "the removed tag stays");
        JsonNode kept = Await.json(api.get("/api/state")).get("mappings").get(0);
        assertEquals("%IX0.1", kept.get("source").get("address").asText());
        assertEquals("WAITING", kept.get("state").get("status").asText(), kept.toString());
        assertTrue(kept.get("state").get("cause").asText().contains("removed from the I/O list"), kept.toString());
        assertTrue(!Await.json(api.get("/api/state")).get("ioList").get("changedOnDisk").asBoolean());

        JsonNode seen = ok(api.post("/api/io-list/acknowledge", null));
        assertEquals(Map.of("removed", 1), JSON.convertValue(seen.get("markers"), Map.class));

        HttpResponse<String> unconfirmed = api.delete("/api/io-list/tags/%25IX0.1");
        assertEquals(409, unconfirmed.statusCode(), unconfirmed.body());
        assertEquals(204, api.delete("/api/io-list/tags/%25IX0.1?confirm=true").statusCode());
        assertEquals(0, Await.json(api.get("/api/state")).get("mappings").size());
        assertEquals(409, api.delete("/api/io-list/tags/%25QX0.0?confirm=true").statusCode(), "still in the list");

        Files.delete(csv);
        assertEquals(404, api.post("/api/io-list/reimport", null).statusCode());
    }

    @Test
    void theSceneShowsWhatTheIoListSaysAndCannotBeBrowsed() throws Exception {
        ok(api.post("/api/io-list", json(Map.of("path", csv.toString()))));
        Await.until("tags listed", () -> bridge.state().tags("c-scene").size() == 3);
        JsonNode tags = Await.json(api.get("/api/connections/c-scene/tags")).get("tags");
        JsonNode eye = tags.get(0);
        assertEquals("%IX0.0", eye.get("address").asText());
        assertEquals("Eye1", eye.get("name").asText());
        assertEquals("BOOL", eye.get("type").asText());
        assertEquals("sensor", eye.get("direction").asText());
        assertEquals("DiffuseSensor1.Output", eye.get("device").asText());
        assertEquals(2, eye.get("line").asInt());
        assertTrue(eye.get("readable").asBoolean() && !eye.get("writable").asBoolean());
        assertEquals("actuator", tags.get(2).get("direction").asText());

        HttpResponse<String> browse = api.post("/api/connections/c-scene/browse", null);
        assertEquals(409, browse.statusCode(), browse.body());
        assertTrue(browse.body().contains("I/O list"), browse.body());

        JsonNode state = Await.json(api.get("/api/state"));
        assertEquals("oip", state.get("simulator").asText());
        assertEquals("import", state.get("scene").get("actions").get(0).asText());
        assertTrue(state.get("scene").get("limits").get(0).asText().contains("%IB"));
        assertTrue(state.get("scene").get("connectionHint").asText().contains("The PLC polls the simulator"));
    }

    @Test
    void belongsToOipConfigurationsOnly() throws Exception {
        HttpResponse<String> replaced = api.put("/api/config", "{\"version\": 2, \"simulator\": \"factory-io\", "
            + "\"paused\": false, \"connections\": [], \"tags\": [], \"mappings\": []}");
        assertEquals(200, replaced.statusCode(), replaced.body());
        HttpResponse<String> refused = api.post("/api/io-list", json(Map.of("path", csv.toString())));
        assertEquals(409, refused.statusCode(), refused.body());
        assertTrue(refused.body().contains("Open Industry Project"), refused.body());
    }

    private static JsonNode ok(HttpResponse<String> response) {
        assertEquals(200, response.statusCode(), response.body());
        return Await.json(response);
    }

    private static String json(Object value) throws Exception {
        return JSON.writeValueAsString(value);
    }
}
