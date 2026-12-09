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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.toddysoft.simulationbridge.Bridge;
import com.toddysoft.simulationbridge.factoryio.driver.web.LogCapture;
import com.toddysoft.simulationbridge.factoryio.driver.web.fake.FakeFactoryIo;
import com.toddysoft.simulationbridge.support.Await;
import com.toddysoft.simulationbridge.support.EventStream;
import com.toddysoft.simulationbridge.support.Fixtures;
import com.toddysoft.simulationbridge.support.InMemoryDriver;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import org.apache.plc4x.java.api.types.PlcValueType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The round-trip measurement: scene → PLC → scene, per leg, through the API. */
class MeasurementTest {

    @TempDir
    Path dir;

    @Test
    void correlatesTheFourTimestampsOfARoundTrip() {
        Measurement m = new Measurement();
        m.sourceChanged("in", 1);
        assertEquals(0, m.samples().size(), "nothing recorded while off");
        m.start("in", "out");
        m.sourceChanged("in", 10);
        m.written("in", 12);
        m.sourceChanged("out", 30);
        m.written("out", 33);
        m.sourceChanged("out", 40); // an output change without a sensor change starts nothing
        m.written("out", 41);
        List<long[]> samples = m.samples();
        assertEquals(1, samples.size());
        long[] s = samples.getFirst();
        assertEquals(List.of(10L, 12L, 30L, 33L), List.of(s[0], s[1], s[2], s[3]));

        // a sensor change while the PLC has not answered supersedes the round trip
        m.sourceChanged("in", 100);
        m.written("in", 101);
        m.sourceChanged("in", 200);
        m.written("in", 202);
        m.sourceChanged("out", 210);
        m.written("out", 215);
        assertEquals(200L, m.samples().get(1)[0]);

        Measurement.Summary summary = m.stop();
        assertFalse(summary.running());
        assertEquals(2, summary.samples());
        assertEquals(List.of("scene to PLC", "PLC reaction", "PLC to scene", "total"),
            summary.legs().stream().map(Measurement.Leg::name).toList());
    }

    @Test
    void keepsAtMostTenThousandSamples() {
        Measurement m = new Measurement();
        m.start("in", "out");
        for (int i = 0; i < Measurement.MAX_SAMPLES + 50; i++) {
            long t = i * 100L;
            m.sourceChanged("in", t);
            m.written("in", t + 1);
            m.sourceChanged("out", t + 2);
            m.written("out", t + 3);
        }
        List<long[]> samples = m.samples();
        assertEquals(Measurement.MAX_SAMPLES, samples.size());
        assertEquals(50 * 100L, samples.getFirst()[0], "the oldest samples are dropped");
    }

    @Test
    void measuresThroughTheApi() throws Exception {
        InMemoryDriver.reset();
        InMemoryDriver.Device plc = InMemoryDriver.device("echo").define("in", PlcValueType.REAL)
            .define("out", PlcValueType.REAL);
        try (FakeFactoryIo fake = FakeFactoryIo.start(); Bridge bridge = Fixtures.startBridge(dir);
             LogCapture log = LogCapture.start()) {
            fake.keepAlive(true);
            Fixtures.Api api = new Fixtures.Api(bridge.uri());
            String scene = Await.connection(api, "Scene", "scene",
                fake.connectionString("polling-interval-ms=5&catalogue-refresh-ms=0"));
            String plcId = Await.connection(api, "Echo", "plc", "memory://echo?subscribe=false&poll-ms=5");
            api.put("/api/connections/" + plcId, "{\"pollIntervalMs\": 5}");
            Await.connected(bridge, scene);
            Await.connected(bridge, plcId);
            String in = Await.json(Await.mapping(api, scene, "INPUT/FLOAT/0", plcId, "in:REAL")).get("id").asText();
            String out = Await.json(Await.mapping(api, plcId, "out:REAL", scene, "OUTPUT/FLOAT/0")).get("id").asText();

            JsonNode idle = Await.json(api.get("/api/measurement"));
            assertFalse(idle.get("running").asBoolean());
            HttpResponse<String> wrong = api.post("/api/measurement",
                "{\"sensorMappingId\": \"" + out + "\", \"actuatorMappingId\": \"" + in + "\"}");
            assertEquals(400, wrong.statusCode(), wrong.body());
            assertTrue(wrong.body().contains("round trip"), wrong.body());

            Thread echo = Thread.ofPlatform().daemon().start(() -> {
                while (!Thread.currentThread().isInterrupted()) {
                    Object value = plc.object("in");
                    if (value != null && !Objects.equals(value, plc.object("out"))) {
                        plc.set("out", value);
                    }
                    Thread.onSpinWait();
                }
            });
            try (EventStream events = new EventStream(bridge.uri())) {
                HttpResponse<String> started = api.post("/api/measurement",
                    "{\"sensorMappingId\": \"" + in + "\", \"actuatorMappingId\": \"" + out + "\"}");
                assertEquals(200, started.statusCode(), started.body());
                for (int i = 1; i <= 20; i++) {
                    float value = i;
                    fake.setValue("Level meter", value);
                    Await.until("round trip " + i, () -> Float.valueOf(value).equals(fake.value("Fill valve")));
                    Thread.sleep(20);
                }
                EventStream.Event running = events.await("measurement", Duration.ofSeconds(5));
                assertTrue(running.data().get("running").asBoolean());
                events.await("scene", Duration.ofSeconds(5));
            } finally {
                echo.interrupt();
            }
            for (long[] s : bridge.engine().measurement().samples()) {
                assertTrue(s[0] <= s[1] && s[1] <= s[2] && s[2] <= s[3], "out of order: " + java.util.Arrays.toString(s));
            }
            JsonNode stopped = Await.json(api.delete("/api/measurement"));
            assertFalse(stopped.get("running").asBoolean());
            assertTrue(stopped.get("samples").asInt() >= 18, stopped.toString());
            JsonNode total = stopped.get("legs").get(3);
            assertEquals("total", total.get("name").asText());
            assertTrue(total.get("medianMs").asDouble() > 0, stopped.toString());
            assertEquals(1, log.lines().stream().filter(l -> l.contains("measurement stopped:")).count(), log.text());
            assertTrue(Await.json(api.get("/api/state")).get("measurement").has("legs"));
        }
    }
}
