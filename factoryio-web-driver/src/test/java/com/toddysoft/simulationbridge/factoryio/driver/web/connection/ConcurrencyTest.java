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

package com.toddysoft.simulationbridge.factoryio.driver.web.connection;

import com.toddysoft.simulationbridge.factoryio.driver.web.fake.FakeFactoryIo;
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

/** No lost writes with 8 threads and at least 100,000 writes on one connection. */
class ConcurrencyTest {

    private static final int THREADS = 8;
    private static final int TAGS_PER_THREAD = 10;
    private static final int ROUNDS = 1250; // 8 x 10 x 1250 = 100,000 tag writes

    @Test
    void noWriteIsLost() throws Exception {
        try (FakeFactoryIo fake = FakeFactoryIo.start()) {
            fake.keepAlive(true);
            for (int t = 0; t < THREADS; t++) {
                for (int i = 0; i < TAGS_PER_THREAD; i++) {
                    fake.addTag(name(t, i), 10 + t * TAGS_PER_THREAD + i, "Int", "Output", -1);
                }
            }
            AtomicInteger failures = new AtomicInteger();
            try (PlcConnection connection = Plc.open(fake.connectionString("catalogue-refresh-ms=0"));
                 ExecutorService pool = Executors.newFixedThreadPool(THREADS)) {
                List<Future<?>> futures = new ArrayList<>();
                for (int t = 0; t < THREADS; t++) {
                    int thread = t;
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
            assertEquals(0, failures.get());
            for (int t = 0; t < THREADS; t++) {
                for (int i = 0; i < TAGS_PER_THREAD; i++) {
                    assertEquals(ROUNDS - 1, fake.value(name(t, i)), name(t, i));
                }
            }
        }
    }

    private static String name(int thread, int index) {
        return "Writer " + thread + "." + index;
    }
}
