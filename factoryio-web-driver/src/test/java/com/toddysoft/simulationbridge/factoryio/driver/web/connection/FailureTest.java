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
import org.apache.plc4x.java.api.exceptions.PlcConnectionException;
import org.apache.plc4x.java.api.messages.PlcReadResponse;
import org.apache.plc4x.java.api.messages.PlcWriteResponse;
import org.apache.plc4x.java.api.types.PlcResponseCode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The edge cases of a failing or changing server. */
class FailureTest {

    private final FakeFactoryIo fake = FakeFactoryIo.start();

    @AfterEach
    void stop() {
        fake.close();
    }

    @Test
    void timeoutGivesEveryTagRemoteBusyWithinTheTimeout() throws Exception {
        try (PlcConnection connection = Plc.open(fake.connectionString("request-timeout-ms=200&catalogue-refresh-ms=0"))) {
            fake.delay(Duration.ofSeconds(2));
            long start = System.nanoTime();
            PlcReadResponse response = Plc.read(connection, "INPUT/FLOAT/0", "INPUT/BIT/1");
            long elapsedMs = (System.nanoTime() - start) / 1_000_000;
            assertEquals(PlcResponseCode.REMOTE_BUSY, response.getResponseCode("INPUT/FLOAT/0"));
            assertEquals(PlcResponseCode.REMOTE_BUSY, response.getResponseCode("INPUT/BIT/1"));
            assertTrue(elapsedMs < 1500, "took " + elapsedMs + " ms");
            PlcWriteResponse write = Plc.write(connection, "OUTPUT/BIT/0", true, "INPUT/BIT/0", true);
            assertEquals(PlcResponseCode.REMOTE_BUSY, write.getResponseCode("OUTPUT/BIT/0"));
            assertEquals(PlcResponseCode.ACCESS_DENIED, write.getResponseCode("INPUT/BIT/0"));
        }
    }

    @Test
    void httpErrorAndMalformedJsonAreRemoteErrors() throws Exception {
        try (PlcConnection connection = Plc.open(fake.connectionString("catalogue-refresh-ms=0"))) {
            fake.failWith(500);
            assertEquals(PlcResponseCode.REMOTE_ERROR, Plc.read(connection, "INPUT/FLOAT/0").getResponseCode("INPUT/FLOAT/0"));
            assertEquals(PlcResponseCode.REMOTE_ERROR, Plc.write(connection, "OUTPUT/BIT/0", true).getResponseCode("OUTPUT/BIT/0"));
            fake.failWith(0);
            fake.malformedJson(true);
            assertEquals(PlcResponseCode.REMOTE_ERROR, Plc.read(connection, "INPUT/FLOAT/0").getResponseCode("INPUT/FLOAT/0"));
            assertEquals(PlcResponseCode.REMOTE_ERROR, Plc.write(connection, "OUTPUT/BIT/0", true).getResponseCode("OUTPUT/BIT/0"));
            fake.malformedJson(false);
            assertEquals(PlcResponseCode.OK, Plc.read(connection, "INPUT/FLOAT/0").getResponseCode("INPUT/FLOAT/0"));
        }
    }

    @Test
    void restartWithNewIdsIsFollowed() throws Exception {
        try (PlcConnection connection = Plc.open(fake.connectionString("catalogue-refresh-ms=60000"))) {
            fake.changeIds();
            fake.setValue("Level meter", 7.5f);
            PlcReadResponse read = Plc.read(connection, "INPUT/FLOAT/0");
            assertEquals(PlcResponseCode.OK, read.getResponseCode("INPUT/FLOAT/0"));
            assertEquals(7.5f, read.getPlcValue("INPUT/FLOAT/0").getFloat());
            fake.changeIds();
            assertEquals(PlcResponseCode.OK, Plc.write(connection, "OUTPUT/FLOAT/0", 2.0f).getResponseCode("OUTPUT/FLOAT/0"));
            assertEquals(2.0f, fake.value("Fill valve"));
        }
    }

    @Test
    void catalogueIsRefreshedOnTheInterval() throws Exception {
        try (PlcConnection connection = Plc.open(fake.connectionString("catalogue-refresh-ms=50"))) {
            fake.addTag("New sensor", 7, "Bit", "Input", true);
            Thread.sleep(100);
            assertEquals(PlcResponseCode.OK, Plc.read(connection, "INPUT/BIT/7").getResponseCode("INPUT/BIT/7"));
        }
    }

    @Test
    void vanishedTagIsNotFoundForReadAndWrite() throws Exception {
        try (PlcConnection connection = Plc.open(fake.connectionString("catalogue-refresh-ms=60000"))) {
            fake.removeTag("Level meter");
            PlcReadResponse read = Plc.read(connection, "INPUT/FLOAT/0", "INPUT/BIT/1");
            assertEquals(PlcResponseCode.NOT_FOUND, read.getResponseCode("INPUT/FLOAT/0"));
            assertEquals(PlcResponseCode.OK, read.getResponseCode("INPUT/BIT/1"));
        }
    }

    @Test
    void writeRacingATagsDisappearance() throws Exception {
        try (PlcConnection connection = Plc.open(fake.connectionString("catalogue-refresh-ms=60000"))) {
            fake.removeTag("Start light");
            PlcWriteResponse write = Plc.write(connection, "name:Start light", true, "name:Stop light", true);
            assertEquals(PlcResponseCode.NOT_FOUND, write.getResponseCode("name:Start light"));
            assertEquals(PlcResponseCode.OK, write.getResponseCode("name:Stop light"));
            assertEquals(true, fake.value("Stop light"));
        }
    }

    @Test
    void connectToAClosedPortFails() {
        int port = fake.port();
        fake.close();
        PlcConnectionException e = assertThrows(PlcConnectionException.class,
            () -> Plc.open("factory-io-web://127.0.0.1:" + port));
        assertTrue(e.getMessage().contains("127.0.0.1:" + port), e.getMessage());
        assertTrue(e.getMessage().toLowerCase().contains("refused") || e.getMessage().contains("unreachable"),
            e.getMessage());
    }

    @Test
    void connectToASlowServerTimesOut() {
        fake.delay(Duration.ofSeconds(2));
        long start = System.nanoTime();
        PlcConnectionException e = assertThrows(PlcConnectionException.class,
            () -> Plc.open(fake.connectionString("request-timeout-ms=200")));
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;
        assertTrue(elapsedMs < 1500, "took " + elapsedMs + " ms");
        assertTrue(e.getMessage().contains("timed out"), e.getMessage());
    }

    @Test
    void requestsAfterCloseFail() throws Exception {
        PlcConnection connection = Plc.open(fake.connectionString());
        connection.close();
        assertFalse(connection.isConnected());
        ExecutionException e = assertThrows(ExecutionException.class,
            () -> connection.readRequestBuilder().addTagAddress("a", "INPUT/BIT/0").build().execute()
                .get(5, TimeUnit.SECONDS));
        assertTrue(e.getCause().getMessage().contains("closed"), e.getCause().getMessage());
    }

    @Test
    void closeDuringAPendingRequestCompletesIt() throws Exception {
        PlcConnection connection = Plc.open(fake.connectionString("request-timeout-ms=2000&catalogue-refresh-ms=0"));
        fake.delay(Duration.ofSeconds(1));
        CompletableFuture<? extends PlcWriteResponse> pending = connection.writeRequestBuilder()
            .addTagAddress("a", "OUTPUT/BIT/0", true).addTagAddress("b", "OUTPUT/BIT/1", true).build().execute();
        CompletableFuture<? extends PlcWriteResponse> queued = connection.writeRequestBuilder()
            .addTagAddress("c", "OUTPUT/BIT/2", true).build().execute();
        Thread.sleep(200);
        connection.close();
        PlcWriteResponse response = pending.get(3, TimeUnit.SECONDS);
        assertEquals(PlcResponseCode.REMOTE_ERROR, response.getResponseCode("a"));
        assertEquals(PlcResponseCode.REMOTE_ERROR, response.getResponseCode("b"));
        assertEquals(PlcResponseCode.REMOTE_ERROR, queued.get(3, TimeUnit.SECONDS).getResponseCode("c"));
    }
}
