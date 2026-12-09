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

package com.toddysoft.simulationbridge.config;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.toddysoft.simulationbridge.Bridge;
import com.toddysoft.simulationbridge.factoryio.driver.web.LogCapture;
import com.toddysoft.simulationbridge.model.Config;
import com.toddysoft.simulationbridge.model.Role;
import com.toddysoft.simulationbridge.model.SimulatorType;
import com.toddysoft.simulationbridge.support.Fixtures;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Configuration format version 2: the simulator type, the watchdog, OIP's I/O list; version 1 still reads. */
class ConfigVersionTest {

    /** A configuration as the bridge wrote it before simulators existed. */
    static final String VERSION_1 = """
        {
          "version": 1,
          "paused": false,
          "connections": [
            {"id": "c-scene", "name": "Scene", "role": "scene",
             "connectionString": "factory-io-web://localhost", "pollIntervalMs": 17,
             "runStateTag": "INPUT/BIT/496"},
            {"id": "c-s7", "name": "Filling S7-1500", "role": "plc",
             "connectionString": "s7://192.168.0.10", "pollIntervalMs": 50}
          ],
          "tags": [],
          "mappings": [
            {"id": "m1", "source": {"connectionId": "c-scene", "address": "INPUT/FLOAT/0"},
             "target": {"connectionId": "c-s7", "address": "%DB1.DBD0:REAL"}, "enabled": true}
          ]
        }
        """;

    /** The OIP example of the configuration contract. */
    static final String OIP = """
        {
          "version": 2,
          "simulator": "oip",
          "paused": false,
          "watchdog": {"enabled": true, "timeoutMs": 1000},
          "connections": [
            {"id": "c-scene", "name": "OIP", "role": "scene",
             "connectionString": "modbus-tcp://127.0.0.1:5020?default-payload-byte-order=LITTLE_ENDIAN_BYTE_SWAP&ping-address=coil:1",
             "pollIntervalMs": 5},
            {"id": "c-cx", "name": "Sorting CX9020", "role": "plc",
             "connectionString": "ads://192.168.0.20", "pollIntervalMs": 20}
          ],
          "tags": [],
          "ioList": {
            "path": "/tmp/line1-io.csv",
            "importedAt": "2026-10-29T10:15:00Z",
            "fileHash": "sha256:3f1c",
            "tags": [
              {"name": "Eye1", "address": "%IX0.0", "type": "BOOL", "direction": "sensor",
               "device": "DiffuseSensor1.Output", "line": 2},
              {"name": "Conveyor1", "address": "%QX0.0", "type": "BOOL", "direction": "actuator",
               "device": "BeltConveyor1.Running", "line": 3, "marker": "new"}
            ],
            "rejected": [
              {"line": 7, "text": "Counter,%MW10,INT,Input,,Counter1.Value", "reason": "memory (%M) is not served by OIP's Modbus server"}
            ]
          },
          "mappings": [
            {"id": "m1", "source": {"connectionId": "c-scene", "address": "%IX0.0"},
             "target": {"connectionId": "c-cx", "address": "MAIN.Eye1"}, "enabled": true},
            {"id": "m2", "source": {"connectionId": "c-cx", "address": "MAIN.Conveyor1"},
             "target": {"connectionId": "c-scene", "address": "%QX0.0"}, "enabled": true}
          ]
        }
        """;

    @TempDir
    Path dir;

    @Test
    void version1IsReadAsFactoryIoAndNotRewrittenByReading() throws Exception {
        Path file = dir.resolve("config.json");
        Files.writeString(file, VERSION_1);
        byte[] before = Files.readAllBytes(file);
        Config config;
        try (LogCapture log = LogCapture.start()) {
            config = new ConfigStore(dir).load().orElseThrow();
            assertEquals(1, log.lines().stream().filter(l -> l.contains("configuration version 1 read as Factory I/O, "
                + "will be stored as version 2")).count(), log.text());
        }
        assertEquals(Config.VERSION, config.version());
        assertEquals(SimulatorType.FACTORY_IO, config.simulator());
        assertFalse(config.watchdogOrDefault().enabled());
        assertEquals(1000, config.watchdogOrDefault().timeoutMs());
        assertNull(config.ioList());
        assertEquals("INPUT/BIT/496", config.scene().orElseThrow().runStateTag());
        assertArrayEquals(before, Files.readAllBytes(file), "reading must not rewrite the file");
    }

    @Test
    void theNextChangeStoresVersion2() throws Exception {
        Files.writeString(dir.resolve("config.json"), VERSION_1);
        ConfigStore store = new ConfigStore(dir);
        store.save(store.load().orElseThrow().withPaused(true));
        String written = Files.readString(dir.resolve("config.json"));
        assertTrue(written.contains("\"version\" : 2"), written);
        assertTrue(written.contains("\"simulator\" : \"factory-io\""), written);
        assertEquals(SimulatorType.FACTORY_IO, store.load().orElseThrow().simulator());
    }

    @Test
    void readsTheOipExample() throws Exception {
        Config config = parse(OIP);
        assertEquals(SimulatorType.OIP, config.simulator());
        assertTrue(config.watchdogOrDefault().enabled());
        assertEquals(2, config.ioList().tags().size());
        assertEquals("new", config.ioList().tags().get(1).marker());
        assertEquals(7, config.ioList().rejected().getFirst().line());
        assertNull(config.scene().orElseThrow().runStateTag(), "OIP has no run-state tag");
        assertEquals(Role.SCENE, config.scene().orElseThrow().role());
        // and back: what is written reads again unchanged
        Config again = ConfigStore.parse(Json.MAPPER.writeValueAsBytes(config), "again");
        assertEquals(config, again);
    }

    @Test
    void oipSceneDefaultsAreOipsNotFactoryIos() throws Exception {
        String withoutPollInterval = OIP.replaceFirst(",\\s*\"pollIntervalMs\": 5}", "}");
        assertFalse(withoutPollInterval.contains("\"pollIntervalMs\": 5"));
        Config config = parse(withoutPollInterval);
        assertEquals(5, config.scene().orElseThrow().pollIntervalMs());
        assertNull(config.scene().orElseThrow().runStateTag());
    }

    @Test
    void refusesWhatVersion2DoesNotAllow() {
        assertRefused(VERSION_1.replace("\"version\": 1", "\"version\": 3"), "newer than this bridge supports");
        assertRefused(OIP.replace("\"simulator\": \"oip\",", ""), "simulator");
        assertRefused(OIP.replace("\"simulator\": \"oip\"", "\"simulator\": \"plant-sim\""), "plant-sim");
        assertRefused(OIP.replace("\"simulator\": \"oip\"", "\"simulator\": \"factory-io\""), "I/O list");
        assertRefused(OIP.replace("\"timeoutMs\": 1000", "\"timeoutMs\": 199"), "200");
        assertRefused(OIP.replace("\"timeoutMs\": 1000", "\"timeoutMs\": 60001"), "60000");
        assertRefused(OIP.replace("modbus-tcp://", "factory-io-web://"), "modbus-tcp");
        assertRefused(OIP.replace("\"pollIntervalMs\": 5", "\"pollIntervalMs\": 1"), "2-100");
        assertRefused(OIP.replace("\"pollIntervalMs\": 5", "\"pollIntervalMs\": 101"), "2-100");
        assertRefused(OIP.replace("\"address\": \"%IX0.0\"},", "\"address\": \"%IX0.1\"},"), "%IX0.1");
        assertRefused(OIP.replace("\"source\": {\"connectionId\": \"c-scene\", \"address\": \"%IX0.0\"}",
            "\"source\": {\"connectionId\": \"c-scene\", \"address\": \"%QX0.0\"}")
            .replace("\"target\": {\"connectionId\": \"c-scene\", \"address\": \"%QX0.0\"}",
                "\"target\": {\"connectionId\": \"c-scene\", \"address\": \"%IX0.0\"}"), "actuator");
        assertRefused(OIP.replace("\"address\": \"%QX0.0\", \"type\": \"BOOL\", \"direction\": \"actuator\"",
            "\"address\": \"%IX0.0\", \"type\": \"BOOL\", \"direction\": \"sensor\""), "twice");
        assertRefused(OIP.replace("\"marker\": \"new\"", "\"marker\": \"shiny\""), "shiny");
        assertRefused(OIP.replace("\"paused\": false,", "\"paused\": false, \"colour\": 1,"), "unknown field 'colour'");
    }

    @Test
    void importOfVersion1IsAcceptedTheSameWay() throws Exception {
        try (Bridge bridge = Fixtures.startBridge(dir)) {
            Fixtures.Api api = new Fixtures.Api(bridge.uri());
            HttpResponse<String> response = api.put("/api/config", VERSION_1);
            assertEquals(200, response.statusCode(), response.body());
            String stored = Files.readString(dir.resolve("config.json"));
            assertTrue(stored.contains("\"simulator\" : \"factory-io\""), stored);
        }
    }

    private static Config parse(String json) throws ConfigException {
        return ConfigStore.parse(json.getBytes(StandardCharsets.UTF_8), "test");
    }

    private static void assertRefused(String json, String expected) {
        ConfigException e = assertThrows(ConfigException.class, () -> parse(json), () -> "accepted: " + json);
        assertTrue(e.getMessage().contains(expected), () -> "'" + expected + "' not in: " + e.getMessage());
    }
}
