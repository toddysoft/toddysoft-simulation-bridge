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

package com.toddysoft.simulationbridge;

import com.toddysoft.simulationbridge.state.MappingState;
import com.toddysoft.simulationbridge.support.Await;
import com.toddysoft.simulationbridge.support.Fixtures;
import com.toddysoft.simulationbridge.support.InMemoryDriver;
import com.toddysoft.simulationbridge.factoryio.driver.web.LogCapture;
import org.apache.plc4x.java.api.types.PlcValueType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What the bridge logs: changes and transitions, not values, never secrets. */
class LoggingTest {

    private static final String SECRET = "hunter2";

    @TempDir
    Path dir;
    private LogCapture log;
    private Bridge bridge;
    private Fixtures.Api api;

    @BeforeEach
    void start() throws Exception {
        InMemoryDriver.reset();
        InMemoryDriver.device("lg-a").define("value", PlcValueType.DINT);
        InMemoryDriver.device("lg-b").define("value", PlcValueType.DINT);
        log = LogCapture.start();
        bridge = Fixtures.startBridge(dir);
        api = new Fixtures.Api(bridge.uri());
    }

    @AfterEach
    void stop() {
        try {
            bridge.close();
        } finally {
            log.close();
        }
    }

    @Test
    void connectionsConfigurationAndTransitions() throws Exception {
        String a = Await.connection(api, "Alpha", "plc", "memory://user:" + SECRET + "@lg-a?password=" + SECRET);
        String b = Await.connection(api, "Beta", "plc", "memory://lg-b");
        Await.connected(bridge, a);
        Await.connected(bridge, b);
        assertTrue(has("INFO", "connection 'Alpha' added"), log.text());
        assertTrue(has("INFO", "connection 'Alpha' connected"), log.text());

        String m = Await.json(Await.mapping(api, a, "value:DINT", b, "value:DINT")).get("id").asText();
        assertTrue(has("INFO", "configuration: mapping"), log.text());

        // Values: nothing per value (counted once the first value went through and the driver's
        // subscription machinery has started, which logs on its own).
        InMemoryDriver.device("lg-a").set("value", 100);
        Await.until("first value", () -> Integer.valueOf(100).equals(InMemoryDriver.device("lg-b").object("value")));
        Thread.sleep(300);
        int before = log.lines().size();
        for (int i = 1; i <= 20; i++) {
            InMemoryDriver.device("lg-a").set("value", i);
            Thread.sleep(10);
        }
        Await.until("20 transferred", () -> Integer.valueOf(20).equals(InMemoryDriver.device("lg-b").object("value")));
        assertEquals(before, log.lines().size(), "lines logged while values flowed: "
            + log.lines().subList(before, log.lines().size()));

        // One WARN per transition into failing, however often it fails.
        InMemoryDriver.device("lg-b").refuseWrites.add("value");
        for (int i = 21; i <= 30; i++) {
            InMemoryDriver.device("lg-a").set("value", i);
            Thread.sleep(20);
        }
        Await.until("failing", () -> bridge.state().mapping(m).orElseThrow().status() == MappingState.Status.FAILING);
        Thread.sleep(300);
        assertEquals(1, count("WARN", "mapping value:DINT → value:DINT failing"), log.text());

        // Back to ok and failing again: a second WARN.
        InMemoryDriver.device("lg-b").refuseWrites.remove("value");
        InMemoryDriver.device("lg-a").set("value", 31);
        Await.until("ok", () -> bridge.state().mapping(m).orElseThrow().status() == MappingState.Status.OK);
        InMemoryDriver.device("lg-b").refuseWrites.add("value");
        InMemoryDriver.device("lg-a").set("value", 32);
        Await.until("failing again", () -> count("WARN", "mapping value:DINT → value:DINT failing") == 2);

        // Disconnect on delete.
        assertEquals(204, api.delete("/api/connections/" + a + "?confirm=true").statusCode());
        Await.until("closed logged", () -> has("INFO", "connection 'Alpha' closed"));

        assertTrue(log.lines().stream().noneMatch(l -> l.contains(SECRET)), log.text());
    }

    @Test
    void driverErrorsDoNotLeakSecrets() throws Exception {
        String id = Await.connection(api, "Leaky", "plc", "memory://user:" + SECRET + "@lg-a?echo-error=true&password=" + SECRET);
        Await.until("failing", () -> bridge.state().connection(id)
            .map(s -> s.error() != null && s.error().contains("cannot connect")).orElse(false));
        Await.until("failure logged", () -> has("WARN", "connection 'Leaky' failing"));
        assertTrue(log.lines().stream().noneMatch(l -> l.contains(SECRET)), log.text());
        String error = bridge.state().connection(id).orElseThrow().error();
        assertTrue(!error.contains(SECRET), error);
        String body = api.get("/api/state").body();
        assertTrue(!body.contains(SECRET), body);
    }

    private boolean has(String level, String text) {
        return count(level, text) > 0;
    }

    private long count(String level, String text) {
        List<String> lines = log.lines(level);
        return lines.stream().filter(l -> l.contains(text)).count();
    }
}
