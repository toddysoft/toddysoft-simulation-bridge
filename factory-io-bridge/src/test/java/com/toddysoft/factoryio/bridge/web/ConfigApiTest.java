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
import com.toddysoft.factoryio.bridge.Bridge;
import com.toddysoft.factoryio.bridge.config.ConfigStore;
import com.toddysoft.factoryio.bridge.support.Await;
import com.toddysoft.factoryio.bridge.support.Fixtures;
import com.toddysoft.factoryio.bridge.support.InMemoryDriver;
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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Export and import of the configuration (FR-004, FR-022) and a damaged file at start. */
class ConfigApiTest {

    @TempDir
    Path dir;
    private Bridge bridge;
    private Fixtures.Api api;

    @BeforeEach
    void devices() {
        InMemoryDriver.reset();
        InMemoryDriver.device("cf-a").define("out", PlcValueType.DINT);
        InMemoryDriver.device("cf-b").define("in", PlcValueType.DINT);
    }

    @AfterEach
    void stop() {
        if (bridge != null) {
            bridge.close();
        }
    }

    private void start() throws Exception {
        bridge = Fixtures.startBridge(dir);
        api = new Fixtures.Api(bridge.uri());
    }

    @Test
    void exportContainsSecretsAndNoSettings() throws Exception {
        start();
        String a = Await.connection(api, "A", "plc", "memory://user:pw1@cf-a?password=pw2");
        HttpResponse<String> export = api.get("/api/config");
        assertEquals(200, export.statusCode());
        assertTrue(export.headers().firstValue("Content-Disposition").orElse("").contains("attachment"), export.headers().toString());
        assertTrue(export.headers().firstValue("Content-Type").orElse("").startsWith("application/json"));
        assertTrue(export.body().contains("memory://user:pw1@cf-a?password=pw2"), export.body());
        assertFalse(export.body().contains("\"http\""), export.body());
        assertFalse(export.body().contains("passwordHash"), export.body());
        // Everywhere else masked.
        assertFalse(api.get("/api/state").body().contains("pw1"));
        assertTrue(Await.json(api.get("/api/state")).get("connections").get(0).get("id").asText().equals(a));
    }

    @Test
    void importReplacesEverything() throws Exception {
        start();
        Await.connection(api, "Old", "plc", "memory://cf-a");
        String imported = """
            {"version": 1, "paused": false,
             "connections": [
               {"id": "c1", "name": "A", "role": "plc", "connectionString": "memory://cf-a"},
               {"id": "c2", "name": "B", "role": "plc", "connectionString": "memory://cf-b"}],
             "tags": [],
             "mappings": [
               {"id": "m1", "source": {"connectionId": "c1", "address": "out:DINT"},
                "target": {"connectionId": "c2", "address": "in:DINT"}, "enabled": true}]}
            """;
        HttpResponse<String> response = api.put("/api/config", imported);
        assertEquals(200, response.statusCode(), response.body());
        JsonNode state = Await.json(api.get("/api/state"));
        assertEquals(2, state.get("connections").size(), state.toString());
        assertTrue(state.toString().contains("\"m1\""));
        assertFalse(state.toString().contains("\"Old\""));
        Await.connected(bridge, "c1");
        Await.connected(bridge, "c2");
        InMemoryDriver.device("cf-a").set("out", 9);
        Await.until("imported mapping works", () -> Integer.valueOf(9).equals(InMemoryDriver.device("cf-b").object("in")));
    }

    @Test
    void anInvalidImportChangesNothing() throws Exception {
        start();
        Await.connection(api, "Kept", "plc", "memory://cf-a");
        String before = api.get("/api/config").body();
        String badMapping = """
            {"version": 1, "paused": false,
             "connections": [{"id": "c1", "name": "A", "role": "plc", "connectionString": "memory://cf-a"}],
             "tags": [],
             "mappings": [{"id": "m1", "source": {"connectionId": "c1", "address": "out:DINT"},
                           "target": {"connectionId": "nope", "address": "in:DINT"}, "enabled": true}]}
            """;
        HttpResponse<String> response = api.put("/api/config", badMapping);
        assertEquals(400, response.statusCode(), response.body());
        assertTrue(response.body().contains("m1") || response.body().contains("nope"), response.body());
        assertEquals(before, api.get("/api/config").body());

        HttpResponse<String> unknownField = api.put("/api/config",
            "{\"version\": 1, \"paused\": false, \"connections\": [], \"tags\": [], \"mappings\": [],\n  \"colour\": 3}");
        assertEquals(400, unknownField.statusCode(), unknownField.body());
        assertTrue(unknownField.body().contains("line 2"), unknownField.body());
        assertTrue(unknownField.body().contains("colour"), unknownField.body());
        assertEquals(before, api.get("/api/config").body());
    }

    @Test
    void aMaskedSecretKeepsTheStoredOne() throws Exception {
        start();
        String a = Await.connection(api, "A", "plc", "memory://cf-a?password=keepme");
        String imported = """
            {"version": 1, "paused": false,
             "connections": [{"id": "%s", "name": "A2", "role": "plc", "connectionString": "memory://cf-a?password=***"}],
             "tags": [], "mappings": []}
            """.formatted(a);
        assertEquals(200, api.put("/api/config", imported).statusCode());
        assertTrue(api.get("/api/config").body().contains("password=keepme"));
    }

    @Test
    void aDamagedFileStopsBridgingUntilImported() throws Exception {
        Files.createDirectories(dir);
        Path file = dir.resolve(ConfigStore.FILE_NAME);
        Files.writeString(file, "{\"version\": 1, \"connections\": [ oops");
        start();
        String error = bridge.state().bridge().configError();
        assertTrue(error != null && error.contains("line 1"), String.valueOf(error));
        assertTrue(api.get("/api/state").body().contains("configError"));
        assertEquals("{\"version\": 1, \"connections\": [ oops", Files.readString(file));
        // Changes are refused while the file is damaged (it would be overwritten).
        assertEquals(500, api.post("/api/connections",
            "{\"name\":\"X\",\"role\":\"plc\",\"connectionString\":\"memory://cf-a\"}").statusCode());
        assertEquals("{\"version\": 1, \"connections\": [ oops", Files.readString(file));

        String good = "{\"version\": 1, \"paused\": false, \"connections\": [], \"tags\": [], \"mappings\": []}";
        assertEquals(200, api.put("/api/config", good).statusCode());
        assertNull(bridge.state().bridge().configError());
        try (var files = Files.list(dir)) {
            assertTrue(files.anyMatch(p -> p.getFileName().toString().startsWith(ConfigStore.FILE_NAME + ".damaged-")));
        }
    }
}
