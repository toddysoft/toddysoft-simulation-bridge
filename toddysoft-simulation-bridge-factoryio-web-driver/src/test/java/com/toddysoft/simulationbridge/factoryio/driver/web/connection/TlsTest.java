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

import com.toddysoft.simulationbridge.factoryio.driver.web.LogCapture;
import com.toddysoft.simulationbridge.factoryio.driver.web.fake.FakeFactoryIo;
import org.apache.plc4x.java.api.PlcConnection;
import org.apache.plc4x.java.api.exceptions.PlcConnectionException;
import org.apache.plc4x.java.api.types.PlcResponseCode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * HTTPS (for a TLS proxy in front of Factory I/O) with full verification by default. Key
 * material is created with the JDK's keytool at test time; nothing is checked in.
 */
class TlsTest {

    private static final String STORE_PASSWORD = "server-pass";
    private static final String TRUST_PASSWORD = "trust-pass-0815";

    @TempDir
    static Path dir;
    private static Path goodKeys;
    private static Path wrongKeys;
    private static Path trustStore;

    @BeforeAll
    static void createKeys() throws Exception {
        goodKeys = dir.resolve("good.p12");
        wrongKeys = dir.resolve("wrong.p12");
        trustStore = dir.resolve("trust.p12");
        keytool("-genkeypair", "-alias", "good", "-keyalg", "EC", "-groupname", "secp256r1", "-dname", "CN=127.0.0.1",
            "-ext", "SAN=IP:127.0.0.1", "-validity", "2", "-keystore", goodKeys.toString(), "-storetype", "PKCS12",
            "-storepass", STORE_PASSWORD);
        keytool("-genkeypair", "-alias", "wrong", "-keyalg", "EC", "-groupname", "secp256r1",
            "-dname", "CN=wrong.example", "-ext", "SAN=DNS:wrong.example", "-validity", "2",
            "-keystore", wrongKeys.toString(), "-storetype", "PKCS12", "-storepass", STORE_PASSWORD);
        for (String[] entry : new String[][] {{"good", goodKeys.toString()}, {"wrong", wrongKeys.toString()}}) {
            Path cert = dir.resolve(entry[0] + ".cer");
            keytool("-exportcert", "-alias", entry[0], "-keystore", entry[1], "-storepass", STORE_PASSWORD,
                "-file", cert.toString());
            keytool("-importcert", "-noprompt", "-alias", entry[0], "-file", cert.toString(),
                "-keystore", trustStore.toString(), "-storetype", "PKCS12", "-storepass", TRUST_PASSWORD);
        }
    }

    private static void keytool(String... args) throws Exception {
        List<String> command = new ArrayList<>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "keytool").toString());
        command.addAll(List.of(args));
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes());
        assertTrue(process.waitFor(60, TimeUnit.SECONDS) && process.exitValue() == 0, String.join(" ", command) + "\n" + output);
    }

    private static SSLContext serverContext(Path keys) throws Exception {
        KeyStore store = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(keys)) {
            store.load(in, STORE_PASSWORD.toCharArray());
        }
        KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(store, STORE_PASSWORD.toCharArray());
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(kmf.getKeyManagers(), null, null);
        return context;
    }

    private static String trust() {
        return "tls.trust-store=" + trustStore + "&tls.trust-store-password=" + TRUST_PASSWORD;
    }

    @Test
    void untrustedCertificateFails() throws Exception {
        try (FakeFactoryIo fake = FakeFactoryIo.startHttps(serverContext(goodKeys))) {
            PlcConnectionException e = assertThrows(PlcConnectionException.class, () -> Plc.open(fake.connectionString()));
            // The JDK's own reason, not just our hint.
            assertTrue(e.getMessage().contains("unable to find valid certification path"), e.getMessage());
            assertTrue(e.getMessage().contains("127.0.0.1:" + fake.port()), e.getMessage());
        }
    }

    @Test
    void trustedCertificateConnects() throws Exception {
        try (FakeFactoryIo fake = FakeFactoryIo.startHttps(serverContext(goodKeys));
             LogCapture log = LogCapture.start();
             PlcConnection connection = Plc.open(fake.connectionString(trust()))) {
            assertEquals(PlcResponseCode.OK, Plc.read(connection, "INPUT/FLOAT/0").getResponseCode("INPUT/FLOAT/0"));
            assertEquals("https", connection.getTransportCode());
            assertTrue(log.lines("WARN").isEmpty(), log.text());
            assertFalse(log.text().contains(TRUST_PASSWORD), log.text());
        }
    }

    @Test
    void hostNameIsVerified() throws Exception {
        try (FakeFactoryIo fake = FakeFactoryIo.startHttps(serverContext(wrongKeys))) {
            PlcConnectionException e = assertThrows(PlcConnectionException.class,
                () -> Plc.open(fake.connectionString(trust())));
            assertTrue(e.getMessage().contains("No subject alternative names matching IP address 127.0.0.1"),
                e.getMessage());
        }
    }

    @Test
    void disabledVerificationConnectsAndWarnsEveryTime() throws Exception {
        try (FakeFactoryIo good = FakeFactoryIo.startHttps(serverContext(goodKeys));
             FakeFactoryIo wrong = FakeFactoryIo.startHttps(serverContext(wrongKeys));
             LogCapture log = LogCapture.start()) {
            for (FakeFactoryIo fake : List.of(good, wrong, good)) {
                try (PlcConnection connection = Plc.open(fake.connectionString("tls.verify=false"))) {
                    assertEquals(PlcResponseCode.OK, Plc.read(connection, "INPUT/BIT/1").getResponseCode("INPUT/BIT/1"));
                }
            }
            long warnings = log.lines("WARN").stream().filter(l -> l.contains("tls.verify=false")).count();
            assertEquals(3, warnings, log.text());
        }
    }

    @Test
    void onlyTls12And13AreEnabled() throws Exception {
        try (FakeFactoryIo fake = FakeFactoryIo.startHttps(serverContext(goodKeys));
             PlcConnection connection = Plc.open(fake.connectionString(trust()))) {
            String[] protocols = ((FactoryIoWebConnection) connection).client().sslParameters().getProtocols();
            assertArrayEquals(new String[] {"TLSv1.3", "TLSv1.2"}, protocols);
        }
    }

    @Test
    void wrongTrustStorePasswordFailsWithoutRevealingIt() throws Exception {
        try (FakeFactoryIo fake = FakeFactoryIo.startHttps(serverContext(goodKeys));
             LogCapture log = LogCapture.start()) {
            PlcConnectionException e = assertThrows(PlcConnectionException.class, () -> Plc.open(
                fake.connectionString("tls.trust-store=" + trustStore + "&tls.trust-store-password=nope-4711")));
            assertTrue(e.getMessage().contains("trust store"), e.getMessage());
            assertFalse(e.getMessage().contains("nope-4711"), e.getMessage());
            assertFalse(log.text().contains("nope-4711"), log.text());
        }
    }

    @Test
    void missingTrustStoreFileFails() throws Exception {
        try (FakeFactoryIo fake = FakeFactoryIo.startHttps(serverContext(goodKeys))) {
            PlcConnectionException e = assertThrows(PlcConnectionException.class,
                () -> Plc.open(fake.connectionString("tls.trust-store=" + dir.resolve("missing.p12"))));
            assertTrue(e.getMessage().contains("missing.p12"), e.getMessage());
        }
    }
}
