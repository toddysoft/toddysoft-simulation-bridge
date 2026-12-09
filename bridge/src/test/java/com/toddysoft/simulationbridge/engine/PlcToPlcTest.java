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
import com.toddysoft.simulationbridge.state.ConnectionState;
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
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Signals between PLCs, with or without the scene. */
class PlcToPlcTest {

    @TempDir
    Path dir;
    private Bridge bridge;
    private Fixtures.Api api;

    @BeforeEach
    void start() throws Exception {
        InMemoryDriver.reset();
        InMemoryDriver.device("pa").define("out", PlcValueType.DINT).define("back", PlcValueType.DINT);
        InMemoryDriver.device("pb").define("in", PlcValueType.DINT).define("other", PlcValueType.DINT);
        InMemoryDriver.device("pc").define("in", PlcValueType.DINT);
        bridge = Fixtures.startBridge(dir);
        api = new Fixtures.Api(bridge.uri());
    }

    @AfterEach
    void stop() {
        bridge.close();
    }

    @Test
    void aToBWithoutAScene() throws Exception {
        String a = connected("A", "memory://pa");
        String b = connected("B", "memory://pb");
        assertEquals(201, Await.mapping(api, a, "out:DINT", b, "in:DINT").statusCode());
        InMemoryDriver.device("pa").set("out", 42);
        Await.until("B.in = 42", () -> Integer.valueOf(42).equals(InMemoryDriver.device("pb").object("in")));
    }

    @Test
    void sameConnectionIsRefused() throws Exception {
        String b = connected("B", "memory://pb");
        HttpResponse<String> response = Await.mapping(api, b, "in:DINT", b, "other:DINT");
        assertEquals(400, response.statusCode(), response.body());
        assertTrue(response.body().contains("different connections"), response.body());
    }

    @Test
    void chainsPropagateAndLoopsAreRefused() throws Exception {
        String a = connected("A", "memory://pa");
        String b = connected("B", "memory://pb");
        String c = connected("C", "memory://pc");
        assertEquals(201, Await.mapping(api, a, "out:DINT", b, "in:DINT").statusCode());
        assertEquals(201, Await.mapping(api, b, "in:DINT", c, "in:DINT").statusCode());
        InMemoryDriver.device("pa").set("out", 7);
        Await.until("C.in = 7", () -> Integer.valueOf(7).equals(InMemoryDriver.device("pc").object("in")));

        HttpResponse<String> loop = Await.mapping(api, c, "in:DINT", a, "out:DINT");
        assertEquals(409, loop.statusCode(), loop.body());
        assertTrue(loop.body().contains("loop"), loop.body());
        for (String address : new String[] {"out:DINT", "in:DINT"}) {
            assertTrue(loop.body().contains(address), "cycle lists " + address + ": " + loop.body());
        }
        // A target that is not on the path is fine.
        assertEquals(201, Await.mapping(api, c, "in:DINT", a, "back:DINT").statusCode());
        InMemoryDriver.device("pa").set("out", 8);
        Await.until("A.back = 8", () -> Integer.valueOf(8).equals(InMemoryDriver.device("pa").object("back")));
    }

    @Test
    void worksWhileTheSceneFails() throws Exception {
        FakeFactoryIo fake = FakeFactoryIo.start();
        String scene;
        try {
            fake.keepAlive(true);
            scene = connected("Scene", fake.connectionString("polling-interval-ms=5&catalogue-refresh-ms=0"));
        } finally {
            fake.close();
        }
        Await.until("scene failing", () -> bridge.state().connection(scene)
            .map(state -> state.status() == ConnectionState.Status.FAILING).orElse(false));
        String a = connected("A", "memory://pa");
        String b = connected("B", "memory://pb");
        assertEquals(201, Await.mapping(api, a, "out:DINT", b, "in:DINT").statusCode());
        InMemoryDriver.device("pa").set("out", 5);
        Await.until("B.in = 5", () -> Integer.valueOf(5).equals(InMemoryDriver.device("pb").object("in")));
    }

    private String connected(String name, String connectionString) throws Exception {
        String id = Await.connection(api, name, "Scene".equals(name) ? "scene" : "plc", connectionString);
        Await.connected(bridge, id);
        return id;
    }
}
