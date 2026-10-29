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

import com.toddysoft.simulationbridge.Bridge;
import com.toddysoft.simulationbridge.state.MappingState;
import com.toddysoft.simulationbridge.state.TagInfo;
import com.toddysoft.simulationbridge.support.Await;
import com.toddysoft.simulationbridge.support.Fixtures;
import com.toddysoft.simulationbridge.support.InMemoryDriver;
import com.toddysoft.simulationbridge.factoryio.driver.web.fake.FakeFactoryIo;
import org.apache.plc4x.java.api.types.PlcValueType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Path;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Every mapping and connection shows what is happening, with a readable cause. */
class MappingStateTest {

    @TempDir
    Path dir;
    private Bridge bridge;
    private Fixtures.Api api;
    private InMemoryDriver.Device source;
    private InMemoryDriver.Device target;

    @BeforeEach
    void start() throws Exception {
        InMemoryDriver.reset();
        source = InMemoryDriver.device("ms-src").define("value", PlcValueType.DINT);
        target = InMemoryDriver.device("ms-dst").define("value", PlcValueType.DINT).define("small", PlcValueType.SINT);
        bridge = Fixtures.startBridge(dir);
        api = new Fixtures.Api(bridge.uri());
    }

    @AfterEach
    void stop() {
        bridge.close();
    }

    /** Source connection subscribing ({@code true}) or polling ({@code false}). */
    private String[] connections(boolean subscribe) throws Exception {
        String a = Await.connection(api, "Source", "plc", "memory://ms-src?subscribe=" + subscribe);
        String b = Await.connection(api, "Target", "plc", "memory://ms-dst");
        Await.connected(bridge, a);
        Await.connected(bridge, b);
        return new String[] {a, b};
    }

    private String map(String a, String sourceAddress, String b, String targetAddress) throws Exception {
        java.net.http.HttpResponse<String> response = Await.mapping(api, a, sourceAddress, b, targetAddress);
        assertEquals(201, response.statusCode(), response.body());
        return Await.json(response).get("id").asText();
    }

    private MappingState state(String id) {
        return bridge.state().mapping(id).orElseThrow();
    }

    private void awaitStatus(String id, MappingState.Status status, String cause) {
        Await.until(id + " " + status + (cause == null ? "" : " (" + cause + ")"), () -> {
            MappingState s = state(id);
            return s.status() == status && (cause == null || (s.cause() != null && s.cause().contains(cause)));
        }, Duration.ofSeconds(5));
    }

    @ParameterizedTest(name = "subscribe={0}")
    @ValueSource(booleans = {true, false})
    void okShowsValuesTimeAndCount(boolean subscribe) throws Exception {
        String[] c = connections(subscribe);
        String m = map(c[0], "value:DINT", c[1], "value:DINT");
        source.set("value", 11);
        Await.until("transferred 11", () -> Integer.valueOf(11).equals(state(m).targetValue()));
        MappingState s = state(m);
        assertEquals(MappingState.Status.OK, s.status());
        assertEquals(11, s.sourceValue());
        assertNotNull(s.lastTransfer());
        assertNotNull(s.since());
        assertTrue(s.transfers() >= 1, s.toString());
    }

    @ParameterizedTest(name = "subscribe={0}")
    @ValueSource(booleans = {true, false})
    void disabledWaitsAndWritesNothing(boolean subscribe) throws Exception {
        String[] c = connections(subscribe);
        String m = map(c[0], "value:DINT", c[1], "value:DINT");
        assertEquals(200, api.put("/api/mappings/" + m, "{\"enabled\":false}").statusCode());
        awaitStatus(m, MappingState.Status.DISABLED, null);
    }

    @ParameterizedTest(name = "subscribe={0}")
    @ValueSource(booleans = {true, false})
    void sourceNotFoundWithinAboutASecondThenOk(boolean subscribe) throws Exception {
        String[] c = connections(subscribe);
        String m = map(c[0], "value:DINT", c[1], "value:DINT");
        source.set("value", 1);
        awaitStatus(m, MappingState.Status.OK, null);
        source.missing.add("value");
        long start = System.nanoTime();
        awaitStatus(m, MappingState.Status.FAILING, "source not found");
        long millis = (System.nanoTime() - start) / 1_000_000;
        assertTrue(millis < 2_500, "detected after " + millis + " ms");
        source.missing.remove("value");
        awaitStatus(m, MappingState.Status.OK, null);
    }

    @ParameterizedTest(name = "subscribe={0}")
    @ValueSource(booleans = {true, false})
    void targetNotFound(boolean subscribe) throws Exception {
        String[] c = connections(subscribe);
        String m = map(c[0], "value:DINT", c[1], "value:DINT");
        target.missing.add("value");
        source.set("value", 2);
        awaitStatus(m, MappingState.Status.FAILING, "target not found");
        target.missing.remove("value");
        source.set("value", 3);
        awaitStatus(m, MappingState.Status.OK, null);
        assertEquals(3, target.object("value"));
    }

    @ParameterizedTest(name = "subscribe={0}")
    @ValueSource(booleans = {true, false})
    void writeRefusedWithItsCode(boolean subscribe) throws Exception {
        String[] c = connections(subscribe);
        String m = map(c[0], "value:DINT", c[1], "value:DINT");
        target.refuseWrites.add("value");
        source.set("value", 4);
        awaitStatus(m, MappingState.Status.FAILING, "write refused (ACCESS_DENIED)");
    }

    @ParameterizedTest(name = "subscribe={0}")
    @ValueSource(booleans = {true, false})
    void conversionFailedWithTheValue(boolean subscribe) throws Exception {
        String[] c = connections(subscribe);
        String m = map(c[0], "value:DINT", c[1], "small:SINT");
        source.set("value", 1000);
        awaitStatus(m, MappingState.Status.FAILING, "conversion failed");
        assertTrue(state(m).cause().contains("1000"), state(m).cause());
        source.set("value", 100);
        awaitStatus(m, MappingState.Status.OK, null);
    }

    @ParameterizedTest(name = "subscribe={0}")
    @ValueSource(booleans = {true, false})
    void connectionFailing(boolean subscribe) throws Exception {
        String[] c = connections(subscribe);
        String m = map(c[0], "value:DINT", c[1], "value:DINT");
        source.set("value", 5);
        awaitStatus(m, MappingState.Status.OK, null);
        source.down = true;
        awaitStatus(m, MappingState.Status.FAILING, "connection 'Source' failing");
        source.down = false;
        awaitStatus(m, MappingState.Status.OK, null);
    }

    @Test
    void sceneRunStateTagVanishedTagAndRename() throws Exception {
        FakeFactoryIo fake = FakeFactoryIo.start();
        try {
            fake.keepAlive(true);
            target.define("level", PlcValueType.REAL);
            String scene = Await.connection(api, "Scene", "scene", fake.connectionString("polling-interval-ms=5&catalogue-refresh-ms=0"));
            String plc = Await.connection(api, "Target", "plc", "memory://ms-dst");
            Await.connected(bridge, scene);
            Await.connected(bridge, plc);

            // Run state from INPUT/BIT/496 ("FACTORY I/O (Running)").
            Await.until("scene stopped", () -> Boolean.FALSE.equals(bridge.state().bridge().sceneRunning()));
            fake.setValue("FACTORY I/O (Running)", true);
            Await.until("scene running", () -> Boolean.TRUE.equals(bridge.state().bridge().sceneRunning()));

            String m = map(scene, "INPUT/FLOAT/0", plc, "level:REAL");
            fake.setValue("Level meter", 2.5f);
            awaitStatus(m, MappingState.Status.OK, null);

            // Tag vanished from the scene, then back at the same address.
            fake.removeTag("Level meter");
            awaitStatus(m, MappingState.Status.FAILING, "source not found");
            fake.addTag("Level meter", 0, "Float", "Input", 3.5f);
            awaitStatus(m, MappingState.Status.OK, null);
            Await.until("3.5 written", () -> Float.valueOf(3.5f).equals(InMemoryDriver.device("ms-dst").object("level")));

            // Renamed at the same address: same mapping, new name shown.
            fake.removeTag("Level meter");
            fake.addTag("Tank level", 0, "Float", "Input", 4.5f);
            Await.until("new name listed", () -> bridge.state().tags(scene).stream()
                .anyMatch(t -> t.address().equals("INPUT/FLOAT/0") && "Tank level".equals(t.name())), Duration.ofSeconds(10));
            awaitStatus(m, MappingState.Status.OK, null);
            Await.until("4.5 written", () -> Float.valueOf(4.5f).equals(InMemoryDriver.device("ms-dst").object("level")));
            assertTrue(bridge.state().tags(scene).stream().map(TagInfo::name).noneMatch("Level meter"::equals));
        } finally {
            fake.close();
        }
    }
}
