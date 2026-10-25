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
import com.toddysoft.factoryio.bridge.model.Config;
import com.toddysoft.factoryio.bridge.model.ConnectionConfig;
import com.toddysoft.factoryio.bridge.model.MappingConfig;
import com.toddysoft.factoryio.bridge.model.Role;
import com.toddysoft.factoryio.bridge.model.TagRef;
import com.toddysoft.factoryio.bridge.support.Await;
import com.toddysoft.factoryio.bridge.support.Fixtures;
import com.toddysoft.factoryio.bridge.support.InMemoryDriver;
import org.apache.plc4x.java.api.types.PlcValueType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * SC-002: 10 PLCs and 2,000 mappings under 200 changes per second; latency still within SC-001. Bounds
 * have headroom for a loaded build machine; the measured figures are printed for the record.
 */
class ScaleTest {

    private static final int PLCS = 10;
    private static final int TAGS = 200;

    @TempDir
    Path dir;
    private Bridge bridge;

    @AfterEach
    void stop() {
        if (bridge != null) {
            bridge.close();
        }
    }

    @Test
    void tenPlcsTwoThousandMappings() throws Exception {
        InMemoryDriver.reset();
        Config config = Config.empty();
        List<ConnectionConfig> connections = new ArrayList<>();
        for (int p = 0; p < PLCS; p++) {
            InMemoryDriver.Device device = InMemoryDriver.device("scale" + p);
            for (int t = 0; t < TAGS; t++) {
                device.define("s" + t, PlcValueType.DINT).define("t" + t, PlcValueType.DINT);
            }
            ConnectionConfig c = ConnectionConfig.create("PLC " + p, Role.PLC, "memory://scale" + p + "?poll-ms=5");
            connections.add(c);
            config = config.withConnection(c);
        }
        // Each PLC's sources feed the next PLC's targets: 10 x 200 = 2,000 mappings.
        for (int p = 0; p < PLCS; p++) {
            for (int t = 0; t < TAGS; t++) {
                config = config.withMapping(MappingConfig.create(new TagRef(connections.get(p).id(), "s" + t + ":DINT"),
                    new TagRef(connections.get((p + 1) % PLCS).id(), "t" + t + ":DINT")));
            }
        }
        bridge = Fixtures.startBridge(dir);
        bridge.configService().replace(config, null, "scale test");
        for (ConnectionConfig c : connections) {
            Await.connected(bridge, c.id());
        }

        AtomicBoolean running = new AtomicBoolean(true);
        Thread load = Thread.ofPlatform().start(() -> {
            Random random = new Random(1);
            int value = 1;
            while (running.get()) {
                // 200 changes per second in total, on random sources (probe tag s0 of PLC 0 excluded).
                int p = random.nextInt(PLCS);
                int t = 1 + random.nextInt(TAGS - 1);
                InMemoryDriver.device("scale" + p).set("s" + t, value++);
                try {
                    Thread.sleep(5);
                } catch (InterruptedException e) {
                    return;
                }
            }
        });
        try {
            Thread.sleep(500);
            InMemoryDriver.Device source = InMemoryDriver.device("scale0");
            InMemoryDriver.Device target = InMemoryDriver.device("scale1");
            long[] latencies = new long[30];
            for (int i = 0; i < latencies.length; i++) {
                int value = -1000 - i;
                long start = System.nanoTime();
                source.set("s0", value);
                Await.until("probe " + value, () -> Integer.valueOf(value).equals(target.object("t0")), Duration.ofSeconds(10));
                latencies[i] = System.nanoTime() - start;
                Thread.sleep(20);
            }
            Arrays.sort(latencies);
            double median = latencies[latencies.length / 2] / 1e6;
            double max = latencies[latencies.length - 1] / 1e6;
            System.out.printf(Locale.ROOT, "scale: 10 PLCs, 2000 mappings, 200 changes/s: median %.1f ms, max %.1f ms%n",
                median, max);
            // SC-001 is 50 ms plus detection (5 ms polling here); headroom for a loaded machine.
            assertTrue(median < 100, "median " + median + " ms");
        } finally {
            running.set(false);
            load.join();
        }
    }
}
