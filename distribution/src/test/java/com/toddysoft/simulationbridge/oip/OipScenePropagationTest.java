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

package com.toddysoft.simulationbridge.oip;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.toddysoft.simulationbridge.Bridge;
import com.toddysoft.simulationbridge.state.TagInfo;
import com.toddysoft.simulationbridge.support.Await;
import com.toddysoft.simulationbridge.support.FakeOipServer;
import com.toddysoft.simulationbridge.support.Fixtures;
import com.toddysoft.simulationbridge.support.InMemoryDriver;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.apache.plc4x.java.api.types.PlcValueType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * An OIP scene bridged to a PLC through the Modbus driver this distribution bundles, against a fake of
 * OIP's Modbus server: OIP addresses become the right Modbus points (0-based on the wire), 32-bit values
 * travel low word first, and a poll cycle reads the sensors in few requests.
 */
class OipScenePropagationTest {

    @TempDir
    Path dir;
    private FakeOipServer oip;
    private Bridge bridge;
    private InMemoryDriver.Device plc;

    @BeforeEach
    void start() throws Exception {
        InMemoryDriver.reset();
        plc = InMemoryDriver.device("oip-plc")
            .define("eye", PlcValueType.BOOL).define("level", PlcValueType.INT)
            .define("weight", PlcValueType.REAL).define("count", PlcValueType.DINT)
            .define("conveyor", PlcValueType.BOOL).define("speed", PlcValueType.REAL)
            .define("position", PlcValueType.DINT).define("valve", PlcValueType.INT);
        oip = FakeOipServer.start();
        Files.writeString(dir.resolve("config.json"), config(oip.connectionString()));
        bridge = Fixtures.startBridge(dir);
        Await.connected(bridge, "c-scene");
        Await.connected(bridge, "c-plc");
    }

    @AfterEach
    void stop() throws Exception {
        try {
            bridge.close();
        } finally {
            oip.close();
        }
    }

    @Test
    void sensorsReachThePlc() {
        oip.setDiscreteInput(3, true);          // %IX0.3
        oip.setInputRegister(2, 1234);           // %IW2
        oip.setInputReal(100, 12.5f);            // %ID50, registers 100-101
        oip.setInputRegisters32(102, -70_000);   // %ID51, registers 102-103
        Await.until("sensors in the PLC", () -> Boolean.TRUE.equals(plc.object("eye"))
            && Objects.equals(plc.object("level"), (short) 1234) && Objects.equals(plc.object("weight"), 12.5f)
            && Objects.equals(plc.object("count"), -70_000));
    }

    @Test
    void actuatorsFollowThePlc() {
        plc.set("conveyor", true);
        plc.set("speed", 3.25f);
        plc.set("position", 123_456);
        plc.set("valve", (short) 42);
        Await.until("actuators in OIP", () -> oip.coil(0) && oip.holdingReal(100) == 3.25f
            && oip.holdingRegisters32(102) == 123_456 && oip.holdingRegister(4) == 42);
        assertFalse(oip.coil(1), "%QX0.0 is coil 0, not coil 1");
    }

    @Test
    void aPollCycleReadsTheSensorsInFewRequests() throws Exception {
        Thread.sleep(300);
        oip.clearRequests();
        Thread.sleep(500);
        List<FakeOipServer.Request> requests = oip.requests();
        long discrete = requests.stream().filter(r -> r.function() == 2).count();
        long registers = requests.stream().filter(r -> r.function() == 4).count();
        assertTrue(discrete >= 20, "polled every 5 ms: " + discrete + " discrete-input reads in 500 ms");
        // one discrete-input read per cycle, and at most one input-register read per contiguous block
        // (registers 2 and 100-103)
        assertTrue(registers <= 2 * discrete + 2, discrete + " FC2, " + registers + " FC4");
        for (FakeOipServer.Request r : requests) {
            if (r.function() == 2) {
                assertTrue(r.start() <= 3 && r.start() + r.count() > 3, "discrete input 3 not read: " + r);
            }
        }
        assertTrue(requests.stream().anyMatch(r -> r.function() == 4 && r.start() <= 100 && r.start() + r.count() >= 104),
            "input registers 100-103 not read in one request: " + requests);
    }

    @Test
    void theSceneListsTheImportedTagsAndKeepsTheDirectionRule() throws Exception {
        Map<String, TagInfo> tags = bridge.state().tags("c-scene").stream()
            .collect(Collectors.toMap(TagInfo::address, Function.identity()));
        assertEquals("Eye1", tags.get("%IX0.3").name());
        assertEquals("REAL", tags.get("%ID50").valueType());
        assertTrue(tags.get("%QX0.0").writable());

        HttpResponse<String> response = Await.mapping(new Fixtures.Api(bridge.uri()), "c-scene", "%QX0.0", "c-plc",
            "eye:BOOL");
        assertEquals(400, response.statusCode(), response.body());
        assertTrue(response.body().contains("actuator"), response.body());
    }

    private static String config(String sceneConnectionString) {
        return """
            {
              "version": 2,
              "simulator": "oip",
              "paused": false,
              "watchdog": {"enabled": false},
              "connections": [
                {"id": "c-scene", "name": "OIP", "role": "scene", "connectionString": "%s", "pollIntervalMs": 5},
                {"id": "c-plc", "name": "PLC", "role": "plc", "connectionString": "memory://oip-plc", "pollIntervalMs": 10}
              ],
              "tags": [
                {"connectionId": "c-plc", "address": "eye:BOOL"}, {"connectionId": "c-plc", "address": "level:INT"},
                {"connectionId": "c-plc", "address": "weight:REAL"}, {"connectionId": "c-plc", "address": "count:DINT"},
                {"connectionId": "c-plc", "address": "conveyor:BOOL"}, {"connectionId": "c-plc", "address": "speed:REAL"},
                {"connectionId": "c-plc", "address": "position:DINT"}, {"connectionId": "c-plc", "address": "valve:INT"}
              ],
              "ioList": {
                "path": "/tmp/io.csv", "importedAt": "2026-10-29T10:00:00Z", "fileHash": "sha256:00",
                "tags": [
                  {"name": "Eye1", "address": "%%IX0.3", "type": "BOOL", "direction": "sensor", "line": 2},
                  {"name": "Level", "address": "%%IW2", "type": "INT", "direction": "sensor", "line": 3},
                  {"name": "Weight", "address": "%%ID50", "type": "REAL", "direction": "sensor", "line": 4},
                  {"name": "Count", "address": "%%ID51", "type": "DINT", "direction": "sensor", "line": 5},
                  {"name": "Conveyor", "address": "%%QX0.0", "type": "BOOL", "direction": "actuator", "line": 6},
                  {"name": "Speed", "address": "%%QD50", "type": "REAL", "direction": "actuator", "line": 7},
                  {"name": "Position", "address": "%%QD51", "type": "DINT", "direction": "actuator", "line": 8},
                  {"name": "Valve", "address": "%%QW4", "type": "INT", "direction": "actuator", "line": 9}
                ]
              },
              "mappings": [
                {"id": "m1", "source": {"connectionId": "c-scene", "address": "%%IX0.3"}, "target": {"connectionId": "c-plc", "address": "eye:BOOL"}},
                {"id": "m2", "source": {"connectionId": "c-scene", "address": "%%IW2"}, "target": {"connectionId": "c-plc", "address": "level:INT"}},
                {"id": "m3", "source": {"connectionId": "c-scene", "address": "%%ID50"}, "target": {"connectionId": "c-plc", "address": "weight:REAL"}},
                {"id": "m4", "source": {"connectionId": "c-scene", "address": "%%ID51"}, "target": {"connectionId": "c-plc", "address": "count:DINT"}},
                {"id": "m5", "source": {"connectionId": "c-plc", "address": "conveyor:BOOL"}, "target": {"connectionId": "c-scene", "address": "%%QX0.0"}},
                {"id": "m6", "source": {"connectionId": "c-plc", "address": "speed:REAL"}, "target": {"connectionId": "c-scene", "address": "%%QD50"}},
                {"id": "m7", "source": {"connectionId": "c-plc", "address": "position:DINT"}, "target": {"connectionId": "c-scene", "address": "%%QD51"}},
                {"id": "m8", "source": {"connectionId": "c-plc", "address": "valve:INT"}, "target": {"connectionId": "c-scene", "address": "%%QW4"}}
              ]
            }
            """.formatted(sceneConnectionString);
    }
}
