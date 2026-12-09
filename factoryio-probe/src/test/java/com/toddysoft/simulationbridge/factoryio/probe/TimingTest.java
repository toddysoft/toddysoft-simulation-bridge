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

package com.toddysoft.simulationbridge.factoryio.probe;

import com.toddysoft.simulationbridge.factoryio.driver.web.connection.Plc;
import com.toddysoft.simulationbridge.factoryio.driver.web.fake.FakeFactoryIo;
import org.apache.plc4x.java.api.PlcConnection;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TimingTest {

    @Test
    void statistics() {
        Timing.Stats stats = Timing.Stats.of(new long[] {5_000_000, 1_000_000, 3_000_000, 2_000_000, 4_000_000});
        assertEquals(3.0, stats.medianMs());
        assertEquals(5.0, stats.p99Ms());
        assertEquals(5.0, stats.maxMs());
        long[] hundred = new long[100];
        for (int i = 0; i < 100; i++) {
            hundred[i] = (i + 1) * 1_000_000L;
        }
        assertEquals(99.0, Timing.Stats.of(hundred).p99Ms());
    }

    @Test
    void timesReadsAndCycles() throws Exception {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        PrintStream out = new PrintStream(buffer, true, StandardCharsets.UTF_8);
        try (FakeFactoryIo fake = FakeFactoryIo.start(); PlcConnection web = Plc.open(fake.connectionString())) {
            fake.setValue("Fill valve", 1.25f);
            fake.clearRequests();
            Timing.run(web, 5, List.of("INPUT/FLOAT/0", "name:Fill valve"), "name:Fill valve", out);
            assertEquals(1.25f, fake.value("Fill valve"), "the cycle writes the original value back");
            long puts = fake.requests().stream().filter(r -> r.method().equals("PUT")).count();
            assertEquals(5, puts);
        }
        String text = buffer.toString(StandardCharsets.UTF_8);
        assertTrue(text.matches("(?s).*read \\(2 tags\\) x5: median \\d+\\.\\d\\d ms, p99 \\d+\\.\\d\\d ms, max \\d+\\.\\d\\d ms.*"), text);
        assertTrue(text.matches("(?s).*write\\+read cycle x5: median \\d+\\.\\d\\d ms.*"), text);
    }

    @Test
    void withoutAWriteTagOnlyReadsAreTimed() throws Exception {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        PrintStream out = new PrintStream(buffer, true, StandardCharsets.UTF_8);
        try (FakeFactoryIo fake = FakeFactoryIo.start(); PlcConnection web = Plc.open(fake.connectionString())) {
            Timing.run(web, 3, List.of("INPUT/FLOAT/0"), null, out);
            assertTrue(fake.requests().stream().noneMatch(r -> r.method().equals("PUT")));
        }
        assertTrue(buffer.toString(StandardCharsets.UTF_8).contains("write+read cycle: skipped"));
    }
}
