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

package com.toddysoft.simulationbridge.oip;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.toddysoft.simulationbridge.Bridge;
import com.toddysoft.simulationbridge.engine.SceneStats;
import com.toddysoft.simulationbridge.support.Await;
import com.toddysoft.simulationbridge.support.FakeOipServer;
import com.toddysoft.simulationbridge.support.Fixtures;
import com.toddysoft.simulationbridge.support.InMemoryDriver;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.apache.plc4x.java.api.types.PlcValueType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Several PLCs on one OIP scene: they work at once, and one that stops answering slows nobody else down. */
class OipMultiPlcTest {

    private static final int PLCS = 5;
    private static final int SENSORS_PER_PLC = 200;

    @TempDir
    Path dir;

    @Test
    void aThousandTagsAndFivePlcsKeepTheFiveMillisecondPoll() throws Exception {
        InMemoryDriver.reset();
        List<InMemoryDriver.Device> plcs = new ArrayList<>();
        for (int p = 0; p < PLCS; p++) {
            InMemoryDriver.Device device = InMemoryDriver.device("multi-" + p).define("out", PlcValueType.BOOL);
            for (int i = 0; i < SENSORS_PER_PLC; i++) {
                device.define("s" + i, PlcValueType.BOOL);
            }
            plcs.add(device);
        }
        try (FakeOipServer oip = FakeOipServer.start()) {
            Files.writeString(dir.resolve("config.json"), config(oip.connectionString()));
            try (Bridge bridge = Fixtures.startBridge(dir)) {
                Await.connected(bridge, "c-scene");
                for (int p = 0; p < PLCS; p++) {
                    Await.connected(bridge, "c-" + p);
                }
                // every PLC gets its sensors, and drives its own actuator
                for (int p = 0; p < PLCS; p++) {
                    oip.setDiscreteInput(p * SENSORS_PER_PLC + 7, true);
                    plcs.get(p).set("out", true);
                }
                Await.until("all PLCs see their sensor and drive their actuator", () -> {
                    for (int p = 0; p < PLCS; p++) {
                        if (!Boolean.TRUE.equals(plcs.get(p).object("s7")) || !oip.coil(p)) {
                            return false;
                        }
                    }
                    return true;
                }, Duration.ofSeconds(10));

                // one PLC stops answering: the others and the scene's poll carry on
                plcs.get(0).delayMs = 3000;
                plcs.get(0).down = true;
                Thread.sleep(300);
                long before = bridge.engine().sceneStats().orElseThrow().polls();
                for (int p = 1; p < PLCS; p++) {
                    oip.setDiscreteInput(p * SENSORS_PER_PLC + 8, true);
                }
                long start = System.nanoTime();
                Await.until("the other PLCs still follow", () -> {
                    for (int p = 1; p < PLCS; p++) {
                        if (!Boolean.TRUE.equals(plcs.get(p).object("s8"))) {
                            return false;
                        }
                    }
                    return true;
                }, Duration.ofSeconds(5));
                long tookMs = (System.nanoTime() - start) / 1_000_000;
                assertTrue(tookMs < 500, "the other PLCs were delayed by " + tookMs + " ms");

                Thread.sleep(1000);
                SceneStats.Summary stats = bridge.engine().sceneStats().orElseThrow();
                assertTrue(stats.polls() - before > 150, "the scene's poll was held up: " + stats);
                assertTrue(stats.pollIntervalMs() >= 4.0 && stats.pollIntervalMs() <= 6.0, stats.toString());
            }
        }
    }

    private static String config(String sceneConnectionString) {
        StringBuilder connections = new StringBuilder();
        StringBuilder tags = new StringBuilder();
        StringBuilder imported = new StringBuilder();
        StringBuilder mappings = new StringBuilder();
        for (int p = 0; p < PLCS; p++) {
            connections.append(",\n{\"id\": \"c-").append(p).append("\", \"name\": \"PLC ").append(p)
                .append("\", \"role\": \"plc\", \"connectionString\": \"memory://multi-").append(p)
                .append("?subscribe=false&poll-ms=5\", \"pollIntervalMs\": 10}");
            tags.append(p == 0 ? "" : ",").append("{\"connectionId\": \"c-").append(p).append("\", \"address\": \"out:BOOL\"}");
            imported.append(p == 0 ? "" : ",").append("{\"name\": \"Out").append(p).append("\", \"address\": \"%QX0.")
                .append(p).append("\", \"type\": \"BOOL\", \"direction\": \"actuator\", \"line\": ").append(p + 2).append("}");
            mappings.append(p == 0 ? "" : ",").append("{\"id\": \"out-").append(p).append("\", \"source\": {\"connectionId\": \"c-")
                .append(p).append("\", \"address\": \"out:BOOL\"}, \"target\": {\"connectionId\": \"c-scene\", \"address\": \"%QX0.")
                .append(p).append("\"}}");
            for (int i = 0; i < SENSORS_PER_PLC; i++) {
                int point = p * SENSORS_PER_PLC + i;
                String address = "%IX" + (point / 8) + "." + (point % 8);
                tags.append(",{\"connectionId\": \"c-").append(p).append("\", \"address\": \"s").append(i).append(":BOOL\"}");
                imported.append(",{\"name\": \"S").append(point).append("\", \"address\": \"").append(address)
                    .append("\", \"type\": \"BOOL\", \"direction\": \"sensor\", \"line\": ").append(point + 10).append("}");
                mappings.append(",{\"id\": \"in-").append(point).append("\", \"source\": {\"connectionId\": \"c-scene\", ")
                    .append("\"address\": \"").append(address).append("\"}, \"target\": {\"connectionId\": \"c-").append(p)
                    .append("\", \"address\": \"s").append(i).append(":BOOL\"}}");
            }
        }
        return "{\"version\": 2, \"simulator\": \"oip\", \"paused\": false, \"watchdog\": {\"enabled\": false},\n"
            + "\"connections\": [{\"id\": \"c-scene\", \"name\": \"OIP\", \"role\": \"scene\", \"connectionString\": \""
            + sceneConnectionString + "\", \"pollIntervalMs\": 5}" + connections + "],\n"
            + "\"tags\": [" + tags + "],\n"
            + "\"ioList\": {\"path\": \"/tmp/io.csv\", \"importedAt\": \"2026-10-29T10:00:00Z\", \"fileHash\": \"sha256:00\", "
            + "\"tags\": [" + imported + "]},\n"
            + "\"mappings\": [" + mappings + "]}";
    }
}
