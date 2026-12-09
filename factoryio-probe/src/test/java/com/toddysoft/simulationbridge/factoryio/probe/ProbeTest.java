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

import com.toddysoft.simulationbridge.factoryio.driver.shm.connection.ShmFixture;
import com.toddysoft.simulationbridge.factoryio.driver.web.fake.FakeFactoryIo;
import org.apache.plc4x.java.api.PlcDriverManager;
import org.apache.plc4x.java.api.exceptions.PlcConnectionException;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The probe end to end, with the shared memory supplied by the fixture. */
class ProbeTest {

    private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
    private final PrintStream out = new PrintStream(buffer, true, StandardCharsets.UTF_8);

    private String text() {
        return buffer.toString(StandardCharsets.UTF_8);
    }

    private static Probe.Environment environment(ShmFixture fixture) {
        return new Probe.Environment(url -> {
            if (url.startsWith("factory-io-shm:")) {
                try {
                    return fixture.open();
                } catch (Exception e) {
                    throw new PlcConnectionException(e.getMessage(), e);
                }
            }
            return PlcDriverManager.getDefault().getConnectionFactory().getConnection(url);
        }, true);
    }

    @Test
    void fullRunAgainstOneScene() throws Exception {
        try (ShmFixture fixture = ShmFixture.fillingTank(); FakeFactoryIo fake = FakeFactoryIo.start(new SharedScene(fixture))) {
            int exit = Probe.run(new String[] {"--web", fake.connectionString(), "--write-test", "name:Start light",
                "--timing", "5"}, out, environment(fixture));
            assertEquals(0, exit, text());
        }
        String text = text();
        assertTrue(text.contains("web: connected"), text);
        assertTrue(text.contains("shm: connected"), text);
        assertTrue(text.contains("same: 21, differs: 0, only web: 0, only shm: 0"), text);
        assertTrue(text.contains("web -> shm: ok"), text);
        assertTrue(text.contains("shm -> web: ok"), text);
        assertTrue(text.contains("read (21 tags) x5"), text);
    }

    @Test
    void sharedMemoryCanBeSkipped() throws Exception {
        try (FakeFactoryIo fake = FakeFactoryIo.start()) {
            int exit = Probe.run(new String[] {"--web", fake.connectionString(), "--no-shm", "--timing", "2"}, out,
                new Probe.Environment(url -> PlcDriverManager.getDefault().getConnectionFactory().getConnection(url), true));
            assertEquals(0, exit, text());
        }
        assertTrue(text().contains("shm: skipped (--no-shm)"), text());
        assertTrue(text().contains("only web: 21"), text());
    }

    @Test
    void sharedMemoryIsSkippedOutsideWindows() throws Exception {
        try (FakeFactoryIo fake = FakeFactoryIo.start()) {
            int exit = Probe.run(new String[] {"--web", fake.connectionString(), "--timing", "2"}, out,
                new Probe.Environment(url -> PlcDriverManager.getDefault().getConnectionFactory().getConnection(url), false));
            assertEquals(0, exit, text());
        }
        assertTrue(text().contains("shm: skipped (not Windows"), text());
    }

    @Test
    void unreachableWebApiIsReportedAndShmStillChecked() throws Exception {
        try (ShmFixture fixture = ShmFixture.fillingTank()) {
            int exit = Probe.run(new String[] {"--web", "factory-io-web://127.0.0.1:1", "--timing", "2"}, out,
                environment(fixture));
            assertEquals(0, exit, text());
        }
        assertTrue(text().contains("web: cannot connect"), text());
        assertTrue(text().contains("only shm: 21"), text());
    }

    @Test
    void nothingToProbeIsAnError() throws Exception {
        int exit = Probe.run(new String[] {"--web", "factory-io-web://127.0.0.1:1", "--no-shm"}, out,
            new Probe.Environment(url -> PlcDriverManager.getDefault().getConnectionFactory().getConnection(url), false));
        assertEquals(1, exit, text());
    }

    @Test
    void usageErrorsExitWith2() throws Exception {
        assertEquals(2, Probe.run(new String[] {"--bogus"}, out, environment(null)));
        assertTrue(text().contains("Usage"), text());
        try (ShmFixture fixture = ShmFixture.fillingTank(); FakeFactoryIo fake = FakeFactoryIo.start(new SharedScene(fixture))) {
            assertEquals(2, Probe.run(new String[] {"--web", fake.connectionString(), "--write-test", "name:Start"}, out,
                environment(fixture)));
        }
    }

    @Test
    void helpExitsWith0() throws Exception {
        assertEquals(0, Probe.run(new String[] {"--help"}, out, environment(null)));
        assertTrue(text().contains("--write-test"), text());
    }
}
