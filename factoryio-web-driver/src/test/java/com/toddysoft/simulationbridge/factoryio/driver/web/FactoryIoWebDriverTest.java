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

package com.toddysoft.simulationbridge.factoryio.driver.web;

import com.toddysoft.simulationbridge.factoryio.driver.web.connection.FactoryIoWebConnection;
import com.toddysoft.simulationbridge.factoryio.driver.web.connection.Plc;
import com.toddysoft.simulationbridge.factoryio.driver.web.fake.FakeFactoryIo;
import org.apache.plc4x.java.api.PlcConnection;
import org.apache.plc4x.java.api.PlcDriver;
import org.apache.plc4x.java.api.PlcDriverManager;
import org.apache.plc4x.java.api.authentication.PlcUsernamePasswordAuthentication;
import org.apache.plc4x.java.api.exceptions.PlcConnectionException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FactoryIoWebDriverTest {

    private final FakeFactoryIo fake = FakeFactoryIo.start();

    @AfterEach
    void stop() {
        fake.close();
    }

    @Test
    void driverManagerFindsTheDriver() throws Exception {
        PlcDriver driver = PlcDriverManager.getDefault().getDriver("factory-io-web");
        assertInstanceOf(FactoryIoWebDriver.class, driver);
        assertEquals("Factory I/O (Web API)", driver.getProtocolName());
        assertEquals(List.of("http", "https"), driver.getMetadata().getSupportedTransportCodes());
    }

    @Test
    void connectsAndLogsOnce() throws Exception {
        try (LogCapture log = LogCapture.start(); PlcConnection connection = Plc.open(fake.connectionString())) {
            assertTrue(connection.isConnected());
            List<String> info = log.lines("INFO").stream().filter(l -> l.contains("factory-io-web: ")).toList();
            assertEquals(1, info.size(), log.text());
            assertTrue(info.getFirst().contains("http://127.0.0.1:" + fake.port() + ", 21 tags"), info.getFirst());
            assertEquals("factory-io-web", connection.getProtocolCode());
            assertEquals("http", connection.getTransportCode());
        }
    }

    @Test
    void defaultPortIs7410() throws Exception {
        try (PlcConnection connection = new FactoryIoWebDriver().getConnection("factory-io-web://127.0.0.1")) {
            assertEquals(URI.create("http://127.0.0.1:7410"), ((FactoryIoWebConnection) connection).getBaseUri());
        }
        try (PlcConnection connection = new FactoryIoWebDriver().getConnection("factory-io-web:https://127.0.0.1")) {
            assertEquals(URI.create("https://127.0.0.1:7410"), ((FactoryIoWebConnection) connection).getBaseUri());
        }
    }

    @Test
    void explicitHttpTransportEqualsTheDefault() throws Exception {
        FactoryIoWebDriver driver = new FactoryIoWebDriver();
        try (PlcConnection plain = driver.getConnection("factory-io-web://127.0.0.1:" + fake.port());
             PlcConnection http = driver.getConnection("factory-io-web:http://127.0.0.1:" + fake.port())) {
            assertEquals(((FactoryIoWebConnection) plain).getBaseUri(), ((FactoryIoWebConnection) http).getBaseUri());
        }
    }

    @Test
    void unsupportedTransportIsRejected() {
        PlcConnectionException e = assertThrows(PlcConnectionException.class,
            () -> new FactoryIoWebDriver().getConnection("factory-io-web:tcp://127.0.0.1"));
        assertTrue(e.getMessage().contains("tcp"), e.getMessage());
    }

    @Test
    void pathOrMissingHostIsRejected() {
        assertThrows(PlcConnectionException.class,
            () -> new FactoryIoWebDriver().getConnection("factory-io-web://127.0.0.1/api"));
        assertThrows(PlcConnectionException.class, () -> new FactoryIoWebDriver().getConnection("factory-io-web://"));
    }

    @Test
    void unknownParametersAreReported() throws Exception {
        try (LogCapture log = LogCapture.start();
             PlcConnection ignored = new FactoryIoWebDriver().getConnection(fake.connectionString("request-timeout=5"))) {
            assertTrue(log.lines("WARN").stream().anyMatch(l -> l.contains("request-timeout")), log.text());
        }
    }

    @Test
    void authenticationIsRejected() {
        PlcConnectionException e = assertThrows(PlcConnectionException.class, () -> new FactoryIoWebDriver()
            .getConnection(fake.connectionString(), new PlcUsernamePasswordAuthentication("user", "secret")));
        assertTrue(e.getMessage().contains("authentication"), e.getMessage());
        assertTrue(!e.getMessage().contains("secret"), e.getMessage());
    }

    @Test
    void plainHttpIsAcceptedForLoopbackHosts() throws Exception {
        FactoryIoWebDriver driver = new FactoryIoWebDriver();
        for (String host : List.of("localhost", "127.0.0.1", "127.1.2.3", "[::1]")) {
            try (PlcConnection connection = driver.getConnection("factory-io-web://" + host + ":" + fake.port())) {
                assertInstanceOf(FactoryIoWebConnection.class, connection);
            }
        }
    }

    @Test
    void plainHttpToARemoteHostNeedsAllowInsecure() {
        fake.clearRequests();
        PlcConnectionException e = assertThrows(PlcConnectionException.class,
            () -> new FactoryIoWebDriver().getConnection("factory-io-web://192.0.2.1"));
        assertTrue(e.getMessage().contains("192.0.2.1"), e.getMessage());
        assertTrue(e.getMessage().contains("allow-insecure"), e.getMessage());
        assertTrue(e.getMessage().contains("https"), e.getMessage());
    }

    @Test
    void allowInsecureWarnsOnEveryConnect() throws Exception {
        try (LogCapture log = LogCapture.start()) {
            for (int i = 0; i < 2; i++) {
                PlcConnection connection = new FactoryIoWebDriver()
                    .getConnection("factory-io-web://192.0.2.1?allow-insecure=true&request-timeout-ms=200");
                // TEST-NET-1 is not routed: the connect fails, but only after warning.
                assertThrows(PlcConnectionException.class, connection::connect);
                connection.close();
            }
            List<String> warnings = log.lines("WARN").stream()
                .filter(l -> l.contains("192.0.2.1") && l.contains("unencrypted")).toList();
            assertEquals(2, warnings.size(), log.text());
        }
    }
}
