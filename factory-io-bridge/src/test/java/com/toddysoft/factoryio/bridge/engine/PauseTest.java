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
import com.toddysoft.factoryio.bridge.state.ConnectionState;
import com.toddysoft.factoryio.bridge.state.MappingState;
import com.toddysoft.factoryio.bridge.support.Await;
import com.toddysoft.factoryio.bridge.support.Fixtures;
import com.toddysoft.factoryio.bridge.support.InMemoryDriver;
import org.apache.plc4x.java.api.types.PlcValueType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Spec user story 7: pause and resume, disable and enable. */
class PauseTest {

    @TempDir
    Path dir;
    private InMemoryDriver.Device a;
    private InMemoryDriver.Device b;

    @BeforeEach
    void devices() {
        InMemoryDriver.reset();
        a = InMemoryDriver.device("pz-a").define("out", PlcValueType.DINT);
        b = InMemoryDriver.device("pz-b").define("in", PlcValueType.DINT);
    }

    private static MappingState state(Bridge bridge, String id) {
        return bridge.state().mapping(id).orElseThrow();
    }

    @Test
    void pauseWritesNothingAndResumeWritesTheCurrentValues() throws Exception {
        try (Bridge bridge = Fixtures.startBridge(dir)) {
            Fixtures.Api api = new Fixtures.Api(bridge.uri());
            String ca = Await.connection(api, "A", "plc", "memory://pz-a");
            String cb = Await.connection(api, "B", "plc", "memory://pz-b");
            Await.connected(bridge, ca);
            Await.connected(bridge, cb);
            String m = Await.json(Await.mapping(api, ca, "out:DINT", cb, "in:DINT")).get("id").asText();
            a.set("out", 1);
            Await.until("1 written", () -> Integer.valueOf(1).equals(b.object("in")));

            assertEquals(200, api.post("/api/bridge/pause", null).statusCode());
            assertTrue(bridge.state().bridge().paused());
            Await.until("paused", () -> state(bridge, m).status() == MappingState.Status.PAUSED);
            int writes = b.writes.get();
            int connects = a.connects.get() + b.connects.get();
            a.set("out", 2);
            a.set("out", 3);
            Await.until("value still shown", () -> Integer.valueOf(3).equals(state(bridge, m).sourceValue()));
            Thread.sleep(300);
            assertEquals(writes, b.writes.get(), "writes while paused");
            assertEquals(1, b.object("in"));
            assertEquals(connects, a.connects.get() + b.connects.get(), "connections stay open");
            assertEquals(ConnectionState.Status.CONNECTED, bridge.state().connection(ca).orElseThrow().status());

            assertEquals(200, api.post("/api/bridge/resume", null).statusCode());
            Await.until("3 written on resume", () -> Integer.valueOf(3).equals(b.object("in")));
            Await.until("ok", () -> state(bridge, m).status() == MappingState.Status.OK);
        }
    }

    @Test
    void aDisabledMappingWritesNothingUntilEnabled() throws Exception {
        try (Bridge bridge = Fixtures.startBridge(dir)) {
            Fixtures.Api api = new Fixtures.Api(bridge.uri());
            String ca = Await.connection(api, "A", "plc", "memory://pz-a");
            String cb = Await.connection(api, "B", "plc", "memory://pz-b");
            Await.connected(bridge, ca);
            Await.connected(bridge, cb);
            String m = Await.json(Await.mapping(api, ca, "out:DINT", cb, "in:DINT")).get("id").asText();
            a.set("out", 1);
            Await.until("1 written", () -> Integer.valueOf(1).equals(b.object("in")));
            assertEquals(200, api.put("/api/mappings/" + m, "{\"enabled\":false}").statusCode());
            Await.until("disabled", () -> state(bridge, m).status() == MappingState.Status.DISABLED);
            int writes = b.writes.get();
            a.set("out", 4);
            Thread.sleep(300);
            assertEquals(writes, b.writes.get());
            assertEquals(200, api.put("/api/mappings/" + m, "{\"enabled\":true}").statusCode());
            Await.until("4 written when enabled", () -> Integer.valueOf(4).equals(b.object("in")));
        }
    }

    @Test
    void pausedSurvivesARestart() throws Exception {
        String m;
        try (Bridge bridge = Fixtures.startBridge(dir)) {
            Fixtures.Api api = new Fixtures.Api(bridge.uri());
            String ca = Await.connection(api, "A", "plc", "memory://pz-a");
            String cb = Await.connection(api, "B", "plc", "memory://pz-b");
            Await.connected(bridge, ca);
            Await.connected(bridge, cb);
            m = Await.json(Await.mapping(api, ca, "out:DINT", cb, "in:DINT")).get("id").asText();
            assertEquals(200, api.post("/api/bridge/pause", null).statusCode());
        }
        a.set("out", 9);
        try (Bridge bridge = Fixtures.startBridge(dir)) {
            assertTrue(bridge.state().bridge().paused());
            Await.until("paused after restart", () -> state(bridge, m).status() == MappingState.Status.PAUSED);
            Thread.sleep(300);
            assertEquals(0, b.object("in"));
        }
    }
}
