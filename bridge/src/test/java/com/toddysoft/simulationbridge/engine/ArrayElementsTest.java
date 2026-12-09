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
import com.toddysoft.simulationbridge.state.TagInfo;
import com.toddysoft.simulationbridge.support.Await;
import com.toddysoft.simulationbridge.support.Fixtures;
import com.toddysoft.simulationbridge.support.InMemoryDriver;
import org.apache.plc4x.java.api.types.PlcValueType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Elements of browsed arrays whose driver lists no element items: the bridge lists them under the array and
 * reads them out of the array's value; they cannot be written (the bridge does not know their addresses).
 */
class ArrayElementsTest {

    @TempDir
    Path dir;
    private Bridge bridge;
    private Fixtures.Api api;

    @BeforeEach
    void start() throws Exception {
        InMemoryDriver.reset();
        InMemoryDriver.device("pa").defineArray("values", PlcValueType.INT, 3).define("plain", PlcValueType.INT);
        InMemoryDriver.device("pb").define("in", PlcValueType.DINT);
        bridge = Fixtures.startBridge(dir);
        api = new Fixtures.Api(bridge.uri());
    }

    @AfterEach
    void stop() {
        bridge.close();
    }

    @Test
    void elementsAreListedUnderTheArrayAndReadOnly() throws Exception {
        String a = connected("A", "memory://pa");
        Await.until("elements listed", () -> tag(a, "values:INT[2]").isPresent());
        TagInfo element = tag(a, "values:INT[1]").orElseThrow();
        assertEquals("values[1]", element.name());
        assertEquals(List.of("values", "[1]"), element.path());
        assertEquals("INT", element.valueType());
        assertTrue(element.readable());
        assertFalse(element.writable(), "the bridge cannot write a single element");
        assertTrue(tag(a, "values:INT").orElseThrow().array(), "the array itself is listed, marked as array");
        assertFalse(element.array());
        assertFalse(tag(a, "plain:INT").orElseThrow().array());
        assertTrue(tag(a, "values:INT[3]").isEmpty(), "only the array's bounds");
        assertTrue(tag(a, "plain:INT[0]").isEmpty(), "no elements for a tag that is no array");
    }

    @Test
    void anElementIsASource() throws Exception {
        elementFlows(connected("A", "memory://pa"));
    }

    @Test
    void anElementIsASourceWhenPolling() throws Exception {
        elementFlows(connected("A", "memory://pa?subscribe=false"));
    }

    @Test
    void anElementIsNoTarget() throws Exception {
        String a = connected("A", "memory://pa");
        String b = connected("B", "memory://pb");
        Await.until("elements listed", () -> tag(a, "values:INT[1]").isPresent());
        HttpResponse<String> response = Await.mapping(api, b, "in:DINT", a, "values:INT[1]");
        assertEquals(400, response.statusCode(), response.body());
        assertTrue(response.body().contains("not writable"), response.body());
    }

    @Test
    void largeArraysListNoElements() throws Exception {
        InMemoryDriver.device("pa").defineArray("big", PlcValueType.BOOL, 5000);
        String a = connected("A", "memory://pa");
        Await.until("array listed", () -> tag(a, "big:BOOL").isPresent());
        assertTrue(tag(a, "big:BOOL[0]").isEmpty());
        assertTrue(tag(a, "values:INT[0]").isPresent(), "small arrays still have their elements");
    }

    private void elementFlows(String a) throws Exception {
        String b = connected("B", "memory://pb");
        Await.until("elements listed", () -> tag(a, "values:INT[1]").isPresent());
        assertEquals(201, Await.mapping(api, a, "values:INT[1]", b, "in:DINT").statusCode());
        InMemoryDriver.device("pa").setArray("values", 5, 6, 7);
        Await.until("B.in = 6", () -> Integer.valueOf(6).equals(InMemoryDriver.device("pb").object("in")));
        InMemoryDriver.device("pa").setArray("values", 5, 9, 7);
        Await.until("B.in = 9", () -> Integer.valueOf(9).equals(InMemoryDriver.device("pb").object("in")));
    }

    private Optional<TagInfo> tag(String connectionId, String address) {
        return bridge.state().tags(connectionId).stream().filter(t -> t.address().equals(address)).findFirst();
    }

    private String connected(String name, String connectionString) throws Exception {
        String id = Await.connection(api, name, "plc", connectionString);
        Await.connected(bridge, id);
        return id;
    }
}
