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

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Spec user story 2: several PLCs of different drivers on one scene at the same time (SC-008: two drivers). */
class MultiPlcTest {

    @TempDir
    Path dir;
    private FakeFactoryIo fake;
    private Bridge bridge;
    private Fixtures.Api api;

    @BeforeEach
    void start() throws Exception {
        InMemoryDriver.reset();
        InMemoryDriver.device("m1").define("level", PlcValueType.REAL).define("light", PlcValueType.BOOL);
        InMemoryDriver.device("m2").define("level", PlcValueType.REAL).define("valve", PlcValueType.REAL);
        fake = FakeFactoryIo.start();
        fake.keepAlive(true);
        bridge = Fixtures.startBridge(dir);
        api = new Fixtures.Api(bridge.uri());
    }

    @AfterEach
    void stop() {
        bridge.close();
        fake.close();
    }

    @Test
    void threePlcsWorkTogether() throws Exception {
        String scene = Await.connection(api, "Scene", "scene", fake.connectionString("polling-interval-ms=5&catalogue-refresh-ms=0"));
        String m1 = Await.connection(api, "Memory 1", "plc", "memory://m1");
        String m2 = Await.connection(api, "Memory 2", "plc", "memory://m2?subscribe=false");
        String sim = Await.connection(api, "Simulated", "plc", "simulated:sim3");
        for (String id : new String[] {scene, m1, m2, sim}) {
            Await.connected(bridge, id);
        }
        assertEquals(201, api.post("/api/connections/" + sim + "/tags", "{\"address\":\"STATE/flow:REAL\"}").statusCode());
        Await.until("simulated tag listed", () -> !bridge.state().tags(sim).isEmpty());

        // The sensor goes to all three PLCs; each PLC drives its own actuator.
        assertEquals(201, Await.mapping(api, scene, "INPUT/FLOAT/0", m1, "level:REAL").statusCode());
        assertEquals(201, Await.mapping(api, scene, "INPUT/FLOAT/0", m2, "level:REAL").statusCode());
        String toSim = Await.json(Await.mapping(api, scene, "INPUT/FLOAT/1", sim, "STATE/flow:REAL")).get("id").asText();
        assertEquals(201, Await.mapping(api, m1, "light:BOOL", scene, "OUTPUT/BIT/0").statusCode());
        assertEquals(201, Await.mapping(api, m2, "valve:REAL", scene, "OUTPUT/FLOAT/0").statusCode());

        fake.setValue("Level meter", 7.5f);
        fake.setValue("Flow meter", 1.25f);
        InMemoryDriver.device("m1").set("light", true);
        InMemoryDriver.device("m2").set("valve", 3.0f);
        Await.until("level in both memory PLCs", () -> Float.valueOf(7.5f).equals(InMemoryDriver.device("m1").object("level"))
            && Float.valueOf(7.5f).equals(InMemoryDriver.device("m2").object("level")));
        Await.until("flow written to the simulated PLC", () -> bridge.state().mapping(toSim)
            .map(s -> Float.valueOf(1.25f).equals(s.targetValue()) && s.status().name().equals("OK")).orElse(false));
        Await.until("light", () -> Boolean.TRUE.equals(fake.value("Start light")));
        Await.until("valve", () -> Float.valueOf(3.0f).equals(fake.value("Fill valve")));
    }
}
