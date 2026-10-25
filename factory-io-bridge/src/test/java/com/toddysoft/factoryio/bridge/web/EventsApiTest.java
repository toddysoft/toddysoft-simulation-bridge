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

import com.toddysoft.factoryio.bridge.Bridge;
import com.toddysoft.factoryio.bridge.support.Await;
import com.toddysoft.factoryio.bridge.support.EventStream;
import com.toddysoft.factoryio.bridge.support.Fixtures;
import com.toddysoft.factoryio.bridge.support.InMemoryDriver;
import org.apache.plc4x.java.api.types.PlcValueType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The live event stream of the UI (FR-017, FR-019). */
class EventsApiTest {

    private static final Duration WAIT = Duration.ofSeconds(5);

    @TempDir
    Path dir;
    private Bridge bridge;
    private Fixtures.Api api;

    @BeforeEach
    void start() throws Exception {
        InMemoryDriver.reset();
        InMemoryDriver.device("ev1").define("src", PlcValueType.DINT);
        InMemoryDriver.device("ev2").define("dst", PlcValueType.DINT);
        bridge = Fixtures.startBridge(dir);
        api = new Fixtures.Api(bridge.uri());
    }

    @AfterEach
    void stop() {
        bridge.close();
    }

    @Test
    void snapshotThenChanges() throws Exception {
        try (EventStream events = new EventStream(bridge.uri())) {
            EventStream.Event snapshot = events.await("snapshot", WAIT);
            assertTrue(snapshot.data().has("connections"), snapshot.data().toString());
            String a = Await.connection(api, "A", "plc", "memory://ev1");
            events.await("config", WAIT);
            // The worker lists the tags, then reports the connection as connected.
            events.await(e -> e.type().equals("tags") && e.data().path("tags").size() == 1, WAIT);
            events.await(e -> e.type().equals("connection") && "CONNECTED".equals(e.data().path("status").asText()), WAIT);
            String b = Await.connection(api, "B", "plc", "memory://ev2");
            Await.connected(bridge, b);
            Await.connected(bridge, a);
            Await.mapping(api, a, "src:DINT", b, "dst:DINT");
            for (int i = 1; i <= 5; i++) {
                InMemoryDriver.device("ev1").set("src", i);
                Thread.sleep(30);
            }
            EventStream.Event values = events.await(e -> e.type().equals("values")
                && e.data().toString().contains("\"targetValue\":5"), WAIT);
            assertTrue(values.data().isArray(), values.data().toString());
        }
    }

    @Test
    void valuesAreBatchedAtLeastTwiceASecond() throws Exception {
        String a = Await.connection(api, "A", "plc", "memory://ev1");
        String b = Await.connection(api, "B", "plc", "memory://ev2");
        Await.connected(bridge, a);
        Await.connected(bridge, b);
        Await.mapping(api, a, "src:DINT", b, "dst:DINT");
        try (EventStream events = new EventStream(bridge.uri())) {
            events.await("snapshot", WAIT);
            long start = System.nanoTime();
            int batches = 0;
            int value = 100;
            while (System.nanoTime() - start < 1_200_000_000L) {
                InMemoryDriver.device("ev1").set("src", value++);
                Thread.sleep(10);
                if (batches < 2) {
                    try {
                        events.await("values", Duration.ofMillis(5));
                        batches++;
                    } catch (AssertionError ignored) {
                        // none yet
                    }
                }
            }
            assertTrue(batches >= 2, "value batches within 1.2 s: " + batches);
        }
    }

    @Test
    void twoClientsSeeAChangeMadeByAThirdRequest() throws Exception {
        try (EventStream one = new EventStream(bridge.uri()); EventStream two = new EventStream(bridge.uri())) {
            one.await("snapshot", WAIT);
            two.await("snapshot", WAIT);
            Await.connection(api, "Shared", "plc", "memory://ev1");
            one.await("config", WAIT);
            two.await("config", WAIT);
        }
    }

    @Test
    void closingTheClientFreesTheServerSide() throws Exception {
        int before = bridge.state().listenerCount();
        EventStream events = new EventStream(bridge.uri());
        events.await("snapshot", WAIT);
        assertEquals(before + 1, bridge.state().listenerCount());
        events.close();
        Await.connection(api, "Trigger", "plc", "memory://ev1"); // a write to the closed stream detects it
        Await.until("listener removed", () -> bridge.state().listenerCount() == before, Duration.ofSeconds(20));
    }
}
