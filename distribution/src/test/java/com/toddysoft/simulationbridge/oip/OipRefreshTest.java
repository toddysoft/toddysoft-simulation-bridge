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

import static org.junit.jupiter.api.Assertions.assertEquals;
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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The bridge reports how fast it actually polls OIP and how often OIP's values change: OIP copies its
 * simulation into the Modbus server's image periodically, and that period is what limits the round trip.
 */
class OipRefreshTest {

    @TempDir
    Path dir;

    @Test
    void reportsThePollAndRefreshIntervals() throws Exception {
        InMemoryDriver.reset();
        try (FakeOipServer oip = FakeOipServer.start()) {
            oip.refreshEvery(Duration.ofMillis(10));
            Files.writeString(dir.resolve("config.json"), """
                {
                  "version": 2, "simulator": "oip", "paused": false,
                  "connections": [
                    {"id": "c-scene", "name": "OIP", "role": "scene", "connectionString": "%s", "pollIntervalMs": 5}
                  ],
                  "tags": [],
                  "ioList": {"path": "/tmp/io.csv", "importedAt": "2026-10-29T10:00:00Z", "fileHash": "sha256:00",
                    "tags": [{"name": "Counter", "address": "%%IW0", "type": "INT", "direction": "sensor", "line": 2}]},
                  "mappings": []
                }
                """.formatted(oip.connectionString()));
            Thread toggler = Thread.ofPlatform().daemon().start(() -> {
                // a value that differs at every refresh of OIP's image
                int value = 0;
                while (!Thread.currentThread().isInterrupted()) {
                    oip.setInputRegister(0, ++value);
                    try {
                        Thread.sleep(1);
                    } catch (InterruptedException e) {
                        return;
                    }
                }
            });
            try (Bridge bridge = Fixtures.startBridge(dir)) {
                Await.connected(bridge, "c-scene");
                Await.until("enough polls", () -> bridge.engine().sceneStats().map(s -> s.polls() > 300).orElse(false),
                    Duration.ofSeconds(10));
                SceneStats.Summary stats = bridge.engine().sceneStats().orElseThrow();
                assertEquals(5, stats.configuredPollMs());
                assertTrue(stats.pollIntervalMs() >= 4.0 && stats.pollIntervalMs() <= 6.0, stats.toString());
                assertTrue(stats.refreshIntervalMs() >= 8.0 && stats.refreshIntervalMs() <= 15.5, stats.toString());
            } finally {
                toggler.interrupt();
            }
        }
    }
}
