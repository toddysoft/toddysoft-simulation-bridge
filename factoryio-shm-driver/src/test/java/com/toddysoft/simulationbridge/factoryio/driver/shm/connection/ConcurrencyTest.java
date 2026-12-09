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

package com.toddysoft.simulationbridge.factoryio.driver.shm.connection;

import com.toddysoft.simulationbridge.factoryio.driver.web.connection.Plc;
import com.toddysoft.simulationbridge.factoryio.driver.web.tag.Direction;
import com.toddysoft.simulationbridge.factoryio.driver.web.tag.TagType;
import org.apache.plc4x.java.api.PlcConnection;
import org.apache.plc4x.java.api.messages.PlcWriteRequest;
import org.apache.plc4x.java.api.messages.PlcWriteResponse;
import org.apache.plc4x.java.api.types.PlcResponseCode;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** No lost writes against simulated shared memory, and several connections sharing one memory. */
class ConcurrencyTest {

    private static final int TAGS_PER_THREAD = 10;
    private static final int ROUNDS = 1250;

    @Test
    void noWriteIsLostOnOneConnection() throws Exception {
        try (ShmFixture fixture = ShmFixture.fillingTank()) {
            nameWriters(fixture, 8);
            try (PlcConnection connection = fixture.open()) {
                assertEquals(0, hammer(List.of(connection), 8));
            }
            assertLastValues(fixture, 8);
        }
    }

    @Test
    void twoConnectionsOnOneMemorySeeEachOther() throws Exception {
        try (ShmFixture fixture = ShmFixture.fillingTank()) {
            nameWriters(fixture, 8);
            try (PlcConnection first = fixture.open(); PlcConnection second = fixture.open()) {
                // Threads 0-3 use the first connection, 4-7 the second.
                assertEquals(0, hammer(List.of(first, second), 8));
                assertEquals(ROUNDS - 1, Plc.read(first, "name:" + name(7, 0)).getPlcValue("name:" + name(7, 0)).getInteger());
                assertEquals(ROUNDS - 1, Plc.read(second, "name:" + name(0, 0)).getPlcValue("name:" + name(0, 0)).getInteger());
            }
            assertLastValues(fixture, 8);
        }
    }

    private static void nameWriters(ShmFixture fixture, int threads) {
        for (int t = 0; t < threads; t++) {
            for (int i = 0; i < TAGS_PER_THREAD; i++) {
                fixture.name(Direction.OUTPUT, TagType.INT, address(t, i), name(t, i));
            }
        }
    }

    /** Runs the writer threads; returns the number of non-OK results. */
    private static int hammer(List<PlcConnection> connections, int threads) throws Exception {
        AtomicInteger failures = new AtomicInteger();
        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            List<Future<?>> futures = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                int thread = t;
                PlcConnection connection = connections.get(t * connections.size() / threads);
                futures.add(pool.submit(() -> {
                    for (int round = 0; round < ROUNDS; round++) {
                        PlcWriteRequest.Builder builder = connection.writeRequestBuilder();
                        for (int i = 0; i < TAGS_PER_THREAD; i++) {
                            builder.addTagAddress("t" + i, "name:" + name(thread, i), round);
                        }
                        PlcWriteResponse response = builder.build().execute().get(10, TimeUnit.SECONDS);
                        for (String tag : response.getTagNames()) {
                            if (response.getResponseCode(tag) != PlcResponseCode.OK) {
                                failures.incrementAndGet();
                            }
                        }
                    }
                    return null;
                }));
            }
            for (Future<?> future : futures) {
                future.get(5, TimeUnit.MINUTES);
            }
        }
        return failures.get();
    }

    private static void assertLastValues(ShmFixture fixture, int threads) {
        for (int t = 0; t < threads; t++) {
            for (int i = 0; i < TAGS_PER_THREAD; i++) {
                assertEquals(ROUNDS - 1, fixture.get(Direction.OUTPUT, TagType.INT, address(t, i)), name(t, i));
            }
        }
    }

    private static int address(int thread, int index) {
        return 10 + thread * TAGS_PER_THREAD + index;
    }

    private static String name(int thread, int index) {
        return "Writer " + thread + "." + index;
    }
}
