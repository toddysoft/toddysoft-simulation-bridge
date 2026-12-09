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

package com.toddysoft.simulationbridge.factoryio.driver.shm;

import com.toddysoft.simulationbridge.factoryio.engineio.shm.LockResult;
import com.toddysoft.simulationbridge.factoryio.driver.shm.connection.ShmFixture;
import com.toddysoft.simulationbridge.factoryio.driver.web.LogCapture;
import com.toddysoft.simulationbridge.factoryio.driver.web.connection.Plc;
import org.apache.plc4x.java.api.PlcConnection;
import org.apache.plc4x.java.api.PlcDriver;
import org.apache.plc4x.java.api.PlcDriverManager;
import org.apache.plc4x.java.api.authentication.PlcUsernamePasswordAuthentication;
import org.apache.plc4x.java.api.exceptions.PlcConnectionException;
import org.apache.plc4x.java.api.types.PlcResponseCode;
import org.junit.jupiter.api.Test;

import java.util.Locale;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

class FactoryIoShmDriverTest {

    private static boolean windows() {
        return System.getProperty("os.name").toLowerCase(Locale.ROOT).startsWith("windows");
    }

    @Test
    void driverManagerFindsTheDriver() throws Exception {
        PlcDriver driver = PlcDriverManager.getDefault().getDriver("factory-io-shm");
        assertInstanceOf(FactoryIoShmDriver.class, driver);
        assertEquals("Factory I/O (shared memory)", driver.getProtocolName());
    }

    @Test
    void aHostIsRejectedWithAHint() {
        PlcConnectionException e = assertThrows(PlcConnectionException.class,
            () -> new FactoryIoShmDriver().getConnection("factory-io-shm://10.211.55.8"));
        assertTrue(e.getMessage().contains("factory-io-web://10.211.55.8"), e.getMessage());
    }

    @Test
    void localhostOrNoHostIsAccepted() throws Exception {
        FactoryIoShmDriver driver = new FactoryIoShmDriver();
        for (String url : new String[] {"factory-io-shm://localhost", "factory-io-shm://LOCALHOST?lock-timeout-ms=5",
            "factory-io-shm://"}) {
            try (PlcConnection connection = driver.getConnection(url)) {
                assertFalse(connection.isConnected());
            }
        }
    }

    @Test
    void aTransportIsRejected() {
        assertThrows(PlcConnectionException.class,
            () -> new FactoryIoShmDriver().getConnection("factory-io-shm:tcp://localhost"));
    }

    @Test
    void authenticationIsRejected() {
        assertThrows(PlcConnectionException.class, () -> new FactoryIoShmDriver()
            .getConnection("factory-io-shm://localhost", new PlcUsernamePasswordAuthentication("u", "p")));
    }

    @Test
    void connectingOutsideWindowsPointsToTheWebApiDriver() {
        assumeFalse(windows(), "on Windows the real shared memory opens");
        PlcConnectionException e = assertThrows(PlcConnectionException.class,
            () -> Plc.open("factory-io-shm://localhost"));
        assertTrue(e.getMessage().contains("Windows"), e.getMessage());
        assertTrue(e.getMessage().contains("factory-io-web://<host>"), e.getMessage());
    }

    @Test
    void connectLogsTheNumberOfNamedTags() throws Exception {
        try (ShmFixture fixture = ShmFixture.fillingTank(); LogCapture log = LogCapture.start();
             PlcConnection connection = fixture.open()) {
            assertTrue(connection.isConnected());
            assertEquals(1, log.lines("INFO").stream().filter(l -> l.contains("factory-io-shm: 21 named tags")).count(),
                log.text());
            assertEquals("factory-io-shm", connection.getProtocolCode());
        }
    }

    @Test
    void lockTimeoutIsRemoteBusy() throws Exception {
        try (ShmFixture fixture = ShmFixture.fillingTank(); PlcConnection connection = fixture.open("lock-timeout-ms=50")) {
            fixture.nextLock(LockResult.TIMED_OUT);
            assertEquals(PlcResponseCode.REMOTE_BUSY, Plc.read(connection, "INPUT/BIT/1").getResponseCode("INPUT/BIT/1"));
            fixture.nextLock(LockResult.TIMED_OUT);
            assertEquals(PlcResponseCode.REMOTE_BUSY,
                Plc.write(connection, "OUTPUT/BIT/0", true).getResponseCode("OUTPUT/BIT/0"));
            // The timeout hit the synchronization before the points were set: nothing was written.
            assertEquals(PlcResponseCode.OK, Plc.read(connection, "INPUT/BIT/1").getResponseCode("INPUT/BIT/1"));
            assertEquals(false, fixture.get(com.toddysoft.simulationbridge.factoryio.driver.web.tag.Direction.OUTPUT,
                com.toddysoft.simulationbridge.factoryio.driver.web.tag.TagType.BIT, 0));
            assertEquals(PlcResponseCode.OK, Plc.write(connection, "OUTPUT/BIT/0", true).getResponseCode("OUTPUT/BIT/0"));
            assertEquals(true, fixture.get(com.toddysoft.simulationbridge.factoryio.driver.web.tag.Direction.OUTPUT,
                com.toddysoft.simulationbridge.factoryio.driver.web.tag.TagType.BIT, 0));
        }
    }

    @Test
    void abandonedMutexIsOkAndWarned() throws Exception {
        try (ShmFixture fixture = ShmFixture.fillingTank(); PlcConnection connection = fixture.open();
             LogCapture log = LogCapture.start()) {
            fixture.nextLock(LockResult.ABANDONED);
            assertEquals(PlcResponseCode.OK, Plc.read(connection, "INPUT/BIT/1").getResponseCode("INPUT/BIT/1"));
            assertTrue(log.lines("WARN").stream().anyMatch(l -> l.contains("abandoned")), log.text());
        }
    }

    @Test
    void useAfterCloseFails() throws Exception {
        try (ShmFixture fixture = ShmFixture.fillingTank()) {
            PlcConnection connection = fixture.open();
            connection.close();
            assertFalse(connection.isConnected());
            ExecutionException e = assertThrows(ExecutionException.class,
                () -> connection.readRequestBuilder().addTagAddress("a", "INPUT/BIT/0").build().execute()
                    .get(5, TimeUnit.SECONDS));
            assertTrue(e.getCause().getMessage().contains("closed"), e.getCause().getMessage());
        }
    }
}
