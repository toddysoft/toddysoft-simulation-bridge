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
import com.toddysoft.factoryio.bridge.state.MappingState;
import com.toddysoft.factoryio.bridge.support.Await;
import com.toddysoft.factoryio.bridge.support.Fixtures;
import com.toddysoft.factoryio.bridge.support.InMemoryDriver;
import org.apache.plc4x.java.api.types.PlcValueType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.http.HttpResponse;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Spec user story 8: transformations applied on the way, edited live, failing visibly. */
class TransformPropagationTest {

    private static final String SCALE = "\"scale\":{\"in1\":0,\"out1\":0,\"in2\":10,\"out2\":27648}";

    @TempDir
    Path dir;
    private Bridge bridge;
    private Fixtures.Api api;
    private String a;
    private String b;

    @BeforeEach
    void start() throws Exception {
        InMemoryDriver.reset();
        InMemoryDriver.device("tp-a").define("volts", PlcValueType.REAL).define("flag", PlcValueType.BOOL)
            .define("big", PlcValueType.DINT);
        InMemoryDriver.device("tp-b").define("raw", PlcValueType.INT).define("led", PlcValueType.BOOL)
            .define("pct", PlcValueType.REAL);
        bridge = Fixtures.startBridge(dir);
        api = new Fixtures.Api(bridge.uri());
        a = Await.connection(api, "A", "plc", "memory://tp-a");
        b = Await.connection(api, "B", "plc", "memory://tp-b");
        Await.connected(bridge, a);
        Await.connected(bridge, b);
    }

    @AfterEach
    void stop() {
        bridge.close();
    }

    private String map(String source, String target, String transformation) throws Exception {
        HttpResponse<String> response = api.post("/api/mappings", "{\"source\":{\"connectionId\":\"" + a + "\",\"address\":\""
            + source + "\"},\"target\":{\"connectionId\":\"" + b + "\",\"address\":\"" + target + "\"},\"transformation\":"
            + transformation + "}");
        assertEquals(201, response.statusCode(), response.body());
        return Await.json(response).get("id").asText();
    }

    private MappingState state(String id) {
        return bridge.state().mapping(id).orElseThrow();
    }

    @Test
    void scalingIntoAnIntTargetNeedsRounding() throws Exception {
        String m = map("volts:REAL", "raw:INT", "{" + SCALE + "}");
        InMemoryDriver.device("tp-a").set("volts", 5.0f);
        Await.until("13824 written", () -> Short.valueOf((short) 13824).equals(InMemoryDriver.device("tp-b").object("raw")));

        InMemoryDriver.device("tp-a").set("volts", 5.01f);
        Await.until("whole-number rule fails visibly", () -> state(m).status() == MappingState.Status.FAILING);
        assertTrue(state(m).cause().contains("whole number"), state(m).cause());
        assertEquals((short) 13824, InMemoryDriver.device("tp-b").object("raw"));

        // Editing applies at once and rewrites the current value.
        assertEquals(200, api.put("/api/mappings/" + m, "{\"transformation\":{" + SCALE + ",\"round\":true}}").statusCode());
        Await.until("13852 written", () -> Short.valueOf((short) 13852).equals(InMemoryDriver.device("tp-b").object("raw")));
        Await.until("ok", () -> state(m).status() == MappingState.Status.OK);
    }

    @Test
    void limitsShowLimited() throws Exception {
        String m = map("big:DINT", "pct:REAL", "{\"limits\":{\"min\":0,\"max\":100}}");
        InMemoryDriver.device("tp-a").set("big", 120);
        Await.until("100 written", () -> Float.valueOf(100f).equals(InMemoryDriver.device("tp-b").object("pct")));
        Await.until("limited", () -> state(m).status() == MappingState.Status.LIMITED);
        assertTrue(state(m).cause().contains("100"), state(m).cause());
        InMemoryDriver.device("tp-a").set("big", 50);
        Await.until("ok", () -> state(m).status() == MappingState.Status.OK);
        assertEquals(50f, InMemoryDriver.device("tp-b").object("pct"));
    }

    @Test
    void expressionsAndFailingEvaluations() throws Exception {
        String m = map("big:DINT", "led:BOOL", "{\"expression\":\"10 / x > 1\"}");
        InMemoryDriver.device("tp-a").set("big", 5);
        Await.until("true written", () -> Boolean.TRUE.equals(InMemoryDriver.device("tp-b").object("led")));
        InMemoryDriver.device("tp-a").set("big", 0);
        Await.until("failing", () -> state(m).status() == MappingState.Status.FAILING);
        assertTrue(state(m).cause().contains("division by zero"), state(m).cause());
        assertTrue(state(m).cause().contains("0"), state(m).cause());
        assertEquals(true, InMemoryDriver.device("tp-b").object("led"));
        InMemoryDriver.device("tp-a").set("big", 20);
        Await.until("false written", () -> Boolean.FALSE.equals(InMemoryDriver.device("tp-b").object("led")));
    }

    @Test
    void invertAndTypeErrorsAreRefusedWhenSaving() throws Exception {
        String m = map("flag:BOOL", "led:BOOL", "{\"invert\":true}");
        InMemoryDriver.device("tp-a").set("flag", true);
        Await.until("inverted", () -> Boolean.FALSE.equals(InMemoryDriver.device("tp-b").object("led")));

        HttpResponse<String> typeError = api.post("/api/mappings", "{\"source\":{\"connectionId\":\"" + a
            + "\",\"address\":\"flag:BOOL\"},\"target\":{\"connectionId\":\"" + b + "\",\"address\":\"pct:REAL\"},"
            + "\"transformation\":{\"expression\":\"x * 2\"}}");
        assertEquals(400, typeError.statusCode(), typeError.body());
        HttpResponse<String> syntax = api.post("/api/mappings/validate", "{\"source\":{\"connectionId\":\"" + a
            + "\",\"address\":\"volts:REAL\"},\"target\":{\"connectionId\":\"" + b + "\",\"address\":\"pct:REAL\"},"
            + "\"transformation\":{\"expression\":\"x *\"}}");
        assertTrue(syntax.body().contains("position"), syntax.body());
        assertTrue(state(m).status() != MappingState.Status.FAILING);
    }
}
