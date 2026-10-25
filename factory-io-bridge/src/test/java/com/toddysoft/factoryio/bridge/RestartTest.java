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

package com.toddysoft.factoryio.bridge;

import com.fasterxml.jackson.databind.JsonNode;
import com.toddysoft.factoryio.bridge.config.ConfigStore;
import com.toddysoft.factoryio.bridge.support.Await;
import com.toddysoft.factoryio.bridge.support.Fixtures;
import com.toddysoft.factoryio.bridge.support.InMemoryDriver;
import org.apache.plc4x.java.api.types.PlcValueType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Spec user story 6: the configuration survives restarts and is on disk before a change is confirmed. */
class RestartTest {

    @TempDir
    Path dir;

    @BeforeEach
    void devices() {
        InMemoryDriver.reset();
        InMemoryDriver.device("rs-a").define("out", PlcValueType.DINT);
        InMemoryDriver.device("rs-b").define("in", PlcValueType.DINT);
    }

    @Test
    void everythingIsRestoredAndPropagates() throws Exception {
        String a;
        String b;
        String mapping;
        try (Bridge bridge = Fixtures.startBridge(dir)) {
            Fixtures.Api api = new Fixtures.Api(bridge.uri());
            a = Await.connection(api, "A", "plc", "memory://rs-a?password=secret");
            b = Await.connection(api, "B", "plc", "memory://rs-b");
            Await.connected(bridge, a);
            Await.connected(bridge, b);
            assertEquals(201, api.post("/api/connections/" + b + "/tags", "{\"address\":\"extra:INT\"}").statusCode());
            mapping = Await.json(Await.mapping(api, a, "out:DINT", b, "in:DINT")).get("id").asText();
            // On disk when the request returned, without a clean shutdown.
            String onDisk = Files.readString(dir.resolve(ConfigStore.FILE_NAME));
            assertTrue(onDisk.contains(mapping), onDisk);
            assertTrue(onDisk.contains("extra:INT"), onDisk);
            assertTrue(onDisk.contains("password=secret"), "stored as entered: " + onDisk);
        }

        long start = System.nanoTime();
        try (Bridge bridge = Fixtures.startBridge(dir)) {
            Fixtures.Api api = new Fixtures.Api(bridge.uri());
            JsonNode state = Await.json(api.get("/api/state"));
            assertEquals(2, state.get("connections").size(), state.toString());
            assertEquals(mapping, state.get("mappings").get(0).get("id").asText(), state.toString());
            assertTrue(bridge.state().tags(b).stream().anyMatch(t -> t.address().equals("extra:INT")));
            InMemoryDriver.device("rs-a").set("out", 77);
            Await.until("propagating after restart",
                () -> Integer.valueOf(77).equals(InMemoryDriver.device("rs-b").object("in")), Duration.ofSeconds(30));
            assertTrue(System.nanoTime() - start < Duration.ofSeconds(30).toNanos());
        }
    }
}
