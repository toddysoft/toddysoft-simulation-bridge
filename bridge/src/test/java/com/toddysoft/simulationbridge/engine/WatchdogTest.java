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

package com.toddysoft.simulationbridge.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.toddysoft.simulationbridge.Bridge;
import com.toddysoft.simulationbridge.factoryio.driver.web.fake.FakeFactoryIo;
import com.toddysoft.simulationbridge.state.MappingState;
import com.toddysoft.simulationbridge.support.Await;
import com.toddysoft.simulationbridge.support.Fixtures;
import com.toddysoft.simulationbridge.support.InMemoryDriver;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import org.apache.plc4x.java.api.types.PlcValueType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A stale PLC's actuators are switched off, as the simulator would do with that PLC alone, while the other
 * PLCs carry on. The same for every simulator; only the default differs (off for Factory I/O, used here).
 */
class WatchdogTest {

    @TempDir
    Path dir;
    private FakeFactoryIo fake;
    private Bridge bridge;
    private Fixtures.Api api;
    private InMemoryDriver.Device a;
    private InMemoryDriver.Device b;
    private String scene;
    private String plcA;
    private String plcB;
    private String valve;

    @BeforeEach
    void start() throws Exception {
        InMemoryDriver.reset();
        a = InMemoryDriver.device("wd-a").define("light", PlcValueType.BOOL).define("handover", PlcValueType.BOOL);
        b = InMemoryDriver.device("wd-b").define("valve", PlcValueType.REAL).define("ready", PlcValueType.BOOL);
        fake = FakeFactoryIo.start();
        fake.keepAlive(true);
        bridge = Fixtures.startBridge(dir);
        bridge.engine().backoff(new Backoff(Duration.ofMillis(100), Duration.ofMillis(200)));
        api = new Fixtures.Api(bridge.uri());
        scene = Await.connection(api, "Scene", "scene", fake.connectionString("polling-interval-ms=5&catalogue-refresh-ms=0"));
        plcA = Await.connection(api, "A", "plc", "memory://wd-a");
        plcB = Await.connection(api, "B", "plc", "memory://wd-b?subscribe=false&poll-ms=5");
        for (String id : new String[] {scene, plcA, plcB}) {
            Await.connected(bridge, id);
        }
        assertEquals(201, Await.mapping(api, plcA, "light:BOOL", scene, "OUTPUT/BIT/0").statusCode());
        valve = Await.json(Await.mapping(api, plcB, "valve:REAL", scene, "OUTPUT/FLOAT/0")).get("id").asText();
        assertEquals(201, Await.mapping(api, plcB, "ready:BOOL", plcA, "handover:BOOL").statusCode());
        a.set("light", true);
        b.set("valve", 4.5f);
        b.set("ready", true);
        Await.until("actuators follow", () -> Boolean.TRUE.equals(fake.value("Start light"))
            && Float.valueOf(4.5f).equals(fake.value("Fill valve")) && Boolean.TRUE.equals(a.object("handover")));
    }

    @AfterEach
    void stop() {
        bridge.close();
        fake.close();
    }

    @Test
    void switchesOffTheActuatorsOfAStalePlcOnly() throws Exception {
        watchdog(true, 1000);
        long down = System.nanoTime();
        b.down = true;
        Await.until("B's actuator off", () -> Float.valueOf(0f).equals(fake.value("Fill valve")), Duration.ofSeconds(5));
        long tookMs = (System.nanoTime() - down) / 1_000_000;
        assertTrue(tookMs <= 1100 + 2 * 200, "switched off after " + tookMs + " ms");
        assertEquals(MappingState.Status.WATCHDOG, bridge.state().mapping(valve).orElseThrow().status());
        assertEquals(Boolean.TRUE, fake.value("Start light"), "A's actuators are not touched");
        assertEquals(Boolean.TRUE, a.object("handover"), "mappings between PLCs are not touched");
        JsonNode health = Await.json(api.get("/api/state")).get("health");
        assertTrue(health.toString().contains("\"" + plcB + "\"") && health.toString().contains("\"healthy\":false"),
            health.toString());

        b.down = false;
        Await.until("B's actuator follows B again", () -> Float.valueOf(4.5f).equals(fake.value("Fill valve")),
            Duration.ofSeconds(5));
        Await.until("mapping OK again", () -> bridge.state().mapping(valve).map(s -> s.status() == MappingState.Status.OK)
            .orElse(false));
    }

    @Test
    void aQuietHealthyPlcNeverTrips() throws Exception {
        watchdog(true, 300);
        Thread.sleep(1500);
        assertEquals(Boolean.TRUE, fake.value("Start light"), "A sends no changes but answers pings");
        assertEquals(Float.valueOf(4.5f), fake.value("Fill valve"));
    }

    @Test
    void whenOffTargetsKeepTheirLastValue() throws Exception {
        watchdog(false, 1000);
        b.down = true;
        Await.until("B failing", () -> bridge.state().mapping(valve).map(s -> s.status() == MappingState.Status.FAILING)
            .orElse(false));
        Thread.sleep(1500);
        assertEquals(Float.valueOf(4.5f), fake.value("Fill valve"));
    }

    @Test
    void refusesTimeoutsOutOfRange() throws Exception {
        HttpResponse<String> refused = api.put("/api/watchdog", "{\"enabled\": true, \"timeoutMs\": 100}");
        assertEquals(400, refused.statusCode(), refused.body());
        assertTrue(refused.body().contains("200"), refused.body());
    }

    private void watchdog(boolean enabled, int timeoutMs) throws Exception {
        HttpResponse<String> response = api.put("/api/watchdog", "{\"enabled\": " + enabled + ", \"timeoutMs\": "
            + timeoutMs + "}");
        assertEquals(200, response.statusCode(), response.body());
        assertEquals(enabled, Await.json(api.get("/api/state")).get("watchdog").get("enabled").asBoolean());
    }
}
