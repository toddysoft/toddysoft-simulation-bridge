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

package com.toddysoft.simulationbridge.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.toddysoft.simulationbridge.Bridge;
import com.toddysoft.simulationbridge.support.Await;
import com.toddysoft.simulationbridge.support.Fixtures;
import com.toddysoft.simulationbridge.support.InMemoryDriver;
import com.toddysoft.simulationbridge.factoryio.driver.web.fake.FakeFactoryIo;
import org.apache.plc4x.java.api.types.PlcValueType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URLEncoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Tags: added by address, removed, re-browsed, read once, filtered and paged. */
class TagsApiTest {

    @TempDir
    Path dir;
    private FakeFactoryIo fake;
    private Bridge bridge;
    private Fixtures.Api api;
    private String plc;
    private String scene;

    @BeforeEach
    void start() throws Exception {
        InMemoryDriver.reset();
        InMemoryDriver.Device device = InMemoryDriver.device("tags");
        for (int i = 0; i < 1000; i++) {
            device.define(String.format("tag%04d", i), PlcValueType.DINT);
        }
        fake = FakeFactoryIo.start();
        bridge = Fixtures.startBridge(dir);
        api = new Fixtures.Api(bridge.uri());
        plc = Await.connection(api, "PLC", "plc", "memory://tags");
        scene = Await.connection(api, "Scene", "scene", fake.connectionString("catalogue-refresh-ms=0"));
        Await.connected(bridge, plc);
        Await.connected(bridge, scene);
    }

    @AfterEach
    void stop() {
        bridge.close();
        fake.close();
    }

    private static String encode(String address) {
        return URLEncoder.encode(address, StandardCharsets.UTF_8).replace("+", "%20");
    }

    @Test
    void addByAddress() throws Exception {
        HttpResponse<String> added = api.post("/api/connections/" + plc + "/tags", "{\"address\":\"extra:REAL\"}");
        assertEquals(201, added.statusCode(), added.body());
        Await.until("listed", () -> bridge.state().tags(plc).stream().anyMatch(t -> t.address().equals("extra:REAL")
            && t.origin().equals("added")));
        HttpResponse<String> refused = api.post("/api/connections/" + plc + "/tags", "{\"address\":\"not an address\"}");
        assertEquals(400, refused.statusCode(), refused.body());
        assertTrue(Await.json(refused).get("message").asText().contains("does not accept"), refused.body());
        HttpResponse<String> onScene = api.post("/api/connections/" + scene + "/tags", "{\"address\":\"INPUT/BIT/0\"}");
        assertEquals(400, onScene.statusCode());
        assertTrue(Await.json(onScene).get("message").asText().contains("browsing"));
        assertEquals(409, api.post("/api/connections/" + plc + "/tags", "{\"address\":\"extra:REAL\"}").statusCode());
    }

    @Test
    void removeAnAddedTag() throws Exception {
        api.post("/api/connections/" + plc + "/tags", "{\"address\":\"extra:REAL\"}");
        Await.until("listed", () -> bridge.state().tags(plc).stream().anyMatch(t -> t.address().equals("extra:REAL")));
        assertEquals(201, Await.mapping(api, scene, "INPUT/FLOAT/0", plc, "extra:REAL").statusCode());
        assertEquals(409, api.delete("/api/connections/" + plc + "/tags/" + encode("extra:REAL")).statusCode());
        String mapping = bridge.engine().config().mappings().getFirst().id();
        api.delete("/api/mappings/" + mapping);
        assertEquals(204, api.delete("/api/connections/" + plc + "/tags/" + encode("extra:REAL")).statusCode());
        assertEquals(404, api.delete("/api/connections/" + plc + "/tags/" + encode("tag0001:DINT")).statusCode(),
            "browsed tags cannot be removed");
    }

    @Test
    void rebrowseAndReadOnce() throws Exception {
        InMemoryDriver.device("tags").define("late", PlcValueType.BOOL);
        assertEquals(204, api.post("/api/connections/" + plc + "/browse", null).statusCode());
        Await.until("new tag after re-browse", () -> bridge.state().tags(plc).stream().anyMatch(t -> t.address().equals("late:BOOL")));
        InMemoryDriver.device("tags").set("tag0007", 77);
        JsonNode value = Await.json(api.get("/api/connections/" + plc + "/tags/" + encode("tag0007:DINT") + "/value"));
        assertEquals(77, value.get("value").asInt());
    }

    @Test
    void nestedBrowseItemsAreListedByTheirPath() throws Exception {
        InMemoryDriver.device("tags").define("Motor.speed", PlcValueType.REAL).define("Motor.on", PlcValueType.BOOL);
        assertEquals(204, api.post("/api/connections/" + plc + "/browse", null).statusCode());
        Await.until("nested tags after re-browse", () -> bridge.state().tags(plc).stream()
            .anyMatch(t -> t.address().equals("Motor.speed:REAL") && "Motor.speed".equals(t.name())));
        assertTrue(bridge.state().tags(plc).stream().anyMatch(t -> t.address().equals("Motor.on:BOOL")));
        assertTrue(bridge.state().tags(plc).stream().anyMatch(t -> t.address().equals("tag0001:DINT")),
            "the other tags are still listed");
        assertTrue(bridge.state().tags(plc).stream().noneMatch(t -> "Motor".equals(t.name())),
            "a container without a tag is not a tag");
        JsonNode speed = Await.json(api.get("/api/connections/" + plc + "/tags?query=motor.speed")).get("tags").get(0);
        assertEquals("[\"Motor\",\"speed\"]", speed.get("path").toString(), "the UI builds its tree from the path");
        JsonNode top = Await.json(api.get("/api/connections/" + plc + "/tags?query=tag0001")).get("tags").get(0);
        assertEquals("[\"tag0001\"]", top.get("path").toString());
    }

    @Test
    void sceneTagValuesAreShownWithoutAMapping() throws Exception {
        String level = sceneAddress("Level meter");
        String fill = sceneAddress("Fill valve");
        fake.setValue("Level meter", 3.5f);
        fake.setValue("Fill valve", 2.25f);
        Await.until("scene input value", () -> near(bridge.state().tagValues(scene).get(level), 3.5));
        Await.until("scene output value", () -> near(bridge.state().tagValues(scene).get(fill), 2.25));
        fake.setValue("Level meter", 4.5f);
        Await.until("changed value", () -> near(bridge.state().tagValues(scene).get(level), 4.5));
        JsonNode values = Await.json(api.get("/api/state")).get("tagValues");
        assertEquals(4.5, values.get(scene).get(level).asDouble(), 1e-6, String.valueOf(values));
        assertTrue(bridge.state().tagValues(plc).isEmpty(), "PLC tags are only read for mappings");
    }

    @Test
    void sceneTagValuesAreStreamed() throws Exception {
        String level = sceneAddress("Level meter");
        try (com.toddysoft.simulationbridge.support.EventStream events =
                 new com.toddysoft.simulationbridge.support.EventStream(bridge.uri())) {
            events.await("snapshot", java.time.Duration.ofSeconds(5));
            fake.setValue("Level meter", 7.25f);
            com.toddysoft.simulationbridge.support.EventStream.Event event = events.await(e -> e.type().equals("tagValues")
                && e.data().toString().contains("\"address\":\"" + level + "\",\"value\":7.25"),
                java.time.Duration.ofSeconds(5));
            assertTrue(event.data().isArray(), event.data().toString());
        }
    }

    private String sceneAddress(String name) {
        Await.until("scene tag " + name, () -> bridge.state().tags(scene).stream().anyMatch(t -> name.equals(t.name())));
        return bridge.state().tags(scene).stream().filter(t -> name.equals(t.name())).findFirst().orElseThrow().address();
    }

    private static boolean near(Object value, double expected) {
        return value instanceof Number n && Math.abs(n.doubleValue() - expected) < 1e-6;
    }

    @Test
    void filterAndPage() throws Exception {
        JsonNode all = Await.json(api.get("/api/connections/" + plc + "/tags"));
        assertEquals(1000, all.get("total").asInt());
        assertEquals(500, all.get("tags").size(), "default page size");
        JsonNode page = Await.json(api.get("/api/connections/" + plc + "/tags?offset=990&limit=50"));
        assertEquals(10, page.get("tags").size());
        JsonNode filtered = Await.json(api.get("/api/connections/" + plc + "/tags?query=TAG012"));
        assertEquals(10, filtered.get("total").asInt(), "case-insensitive substring");
        JsonNode byName = Await.json(api.get("/api/connections/" + scene + "/tags?query=level"));
        assertEquals("INPUT/FLOAT/0", byName.get("tags").get(0).get("address").asText());
        assertEquals("Level meter", byName.get("tags").get(0).get("name").asText());
    }
}
