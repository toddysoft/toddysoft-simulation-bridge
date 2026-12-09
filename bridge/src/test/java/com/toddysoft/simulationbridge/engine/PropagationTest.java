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
import com.toddysoft.simulationbridge.support.Await;
import com.toddysoft.simulationbridge.support.Fixtures;
import com.toddysoft.simulationbridge.support.InMemoryDriver;
import com.toddysoft.simulationbridge.factoryio.driver.web.fake.FakeFactoryIo;
import org.apache.plc4x.java.api.types.PlcValueType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A sensor to a PLC and a PLC tag to an actuator, within 50 ms plus detection. */
class PropagationTest {

    @TempDir
    Path dir;
    private FakeFactoryIo fake;
    private Bridge bridge;
    private Fixtures.Api api;
    private InMemoryDriver.Device plc;

    @BeforeEach
    void start() throws Exception {
        InMemoryDriver.reset();
        plc = InMemoryDriver.device("plc1").define("level", PlcValueType.REAL).define("valve", PlcValueType.REAL);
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

    private String[] connect(boolean subscribe) throws Exception {
        String scene = Await.connection(api, "Scene", "scene",
            fake.connectionString("polling-interval-ms=5&catalogue-refresh-ms=0"));
        String plcId = Await.connection(api, "PLC 1", "plc", "memory://plc1?subscribe=" + subscribe + "&poll-ms=5");
        api.put("/api/connections/" + plcId, "{\"pollIntervalMs\": 5}");
        Await.connected(bridge, scene);
        Await.connected(bridge, plcId);
        return new String[] {scene, plcId};
    }

    @ParameterizedTest(name = "subscribe={0}")
    @ValueSource(booleans = {true, false})
    void sensorToPlcAndPlcToActuator(boolean subscribe) throws Exception {
        String[] ids = connect(subscribe);
        fake.setValue("Level meter", 2.5f);
        HttpResponse<String> created = Await.mapping(api, ids[0], "INPUT/FLOAT/0", ids[1], "level:REAL");
        assertEquals(201, created.statusCode(), created.body());
        Await.until("initial level", () -> Float.valueOf(2.5f).equals(plc.object("level")));
        fake.setValue("Level meter", 3.25f);
        Await.until("level change", () -> Float.valueOf(3.25f).equals(plc.object("level")));

        assertEquals(201, Await.mapping(api, ids[1], "valve:REAL", ids[0], "OUTPUT/FLOAT/0").statusCode());
        plc.set("valve", 4.0f);
        Await.until("valve follows", () -> Float.valueOf(4.0f).equals(fake.value("Fill valve")));

        String mappingId = Await.json(created).get("id").asText();
        assertEquals(204, api.delete("/api/mappings/" + mappingId).statusCode());
        fake.setValue("Level meter", 9.0f);
        Thread.sleep(300);
        assertEquals(3.25f, plc.object("level"), "no propagation after removing the mapping; last value kept");
    }

    @ParameterizedTest(name = "subscribe={0}")
    @ValueSource(booleans = {true, false})
    void latency(boolean subscribe) throws Exception {
        String[] ids = connect(subscribe);
        assertEquals(201, Await.mapping(api, ids[0], "INPUT/FLOAT/0", ids[1], "level:REAL").statusCode());
        assertEquals(201, Await.mapping(api, ids[1], "valve:REAL", ids[0], "OUTPUT/FLOAT/0").statusCode());
        Await.until("initial", () -> plc.object("level") != null);
        long[] toPlc = new long[30];
        long[] toScene = new long[30];
        for (int i = 0; i < 30; i++) {
            float value = 100 + i;
            long start = System.nanoTime();
            fake.setValue("Level meter", value);
            Await.until("level " + value, () -> Float.valueOf(value).equals(plc.object("level")));
            toPlc[i] = System.nanoTime() - start;
            start = System.nanoTime();
            plc.set("valve", value);
            Await.until("valve " + value, () -> Float.valueOf(value).equals(fake.value("Fill valve")));
            toScene[i] = System.nanoTime() - start;
        }
        double medianToPlc = median(toPlc);
        double medianToScene = median(toScene);
        System.out.printf(java.util.Locale.ROOT, "latency subscribe=%s: scene -> PLC median %.1f ms, PLC -> scene median %.1f ms%n",
            subscribe, medianToPlc, medianToScene);
        // 50 ms plus detection (poll interval 5 ms here).
        assertTrue(medianToPlc < 55, "scene -> PLC median " + medianToPlc + " ms");
        assertTrue(medianToScene < 55, "PLC -> scene median " + medianToScene + " ms");
    }

    private static double median(long[] nanos) {
        long[] sorted = nanos.clone();
        Arrays.sort(sorted);
        return sorted[sorted.length / 2] / 1e6;
    }
}
