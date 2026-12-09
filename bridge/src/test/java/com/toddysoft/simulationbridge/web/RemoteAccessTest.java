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

package com.toddysoft.simulationbridge.web;

import com.toddysoft.simulationbridge.Bridge;
import com.toddysoft.simulationbridge.config.ConfigException;
import com.toddysoft.simulationbridge.config.Settings;
import com.toddysoft.simulationbridge.config.SettingsStore;
import com.toddysoft.simulationbridge.factoryio.driver.web.LogCapture;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Remote access: refused without protection, HTTPS and a password otherwise. */
class RemoteAccessTest {

    private static final String STORE_PASSWORD = "store-pass";
    private static final String PASSWORD = "bridge-password";

    @TempDir
    static Path keys;
    private static Path keyStore;
    private static Path trustStore;
    private static String hash;

    @TempDir
    Path dir;

    @BeforeAll
    static void createKeys() throws Exception {
        keyStore = keys.resolve("bridge.p12");
        trustStore = keys.resolve("trust.p12");
        keytool("-genkeypair", "-alias", "bridge", "-keyalg", "EC", "-groupname", "secp256r1", "-dname", "CN=127.0.0.1",
            "-ext", "SAN=IP:127.0.0.1", "-validity", "2", "-keystore", keyStore.toString(), "-storetype", "PKCS12",
            "-storepass", STORE_PASSWORD);
        Path cert = keys.resolve("bridge.cer");
        keytool("-exportcert", "-alias", "bridge", "-keystore", keyStore.toString(), "-storepass", STORE_PASSWORD,
            "-file", cert.toString());
        keytool("-importcert", "-noprompt", "-alias", "bridge", "-file", cert.toString(), "-keystore", trustStore.toString(),
            "-storetype", "PKCS12", "-storepass", STORE_PASSWORD);
        hash = Passwords.hash(PASSWORD.toCharArray());
    }

    private static void keytool(String... args) throws Exception {
        List<String> command = new ArrayList<>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "keytool").toString());
        command.addAll(List.of(args));
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes());
        assertTrue(process.waitFor(60, TimeUnit.SECONDS) && process.exitValue() == 0, String.join(" ", command) + "\n" + output);
    }

    private void settings(String json) throws Exception {
        Files.createDirectories(dir);
        Files.writeString(dir.resolve(SettingsStore.FILE_NAME), json);
    }

    private String remote(boolean allowHttp, boolean tls, String passwordHash) {
        return "{\"http\": {\"port\": 0, \"bind\": \"127.0.0.1\"}, \"remote\": {\"enabled\": true, \"allowHttp\": " + allowHttp
            + "}, \"tls\": {\"keyStore\": " + (tls ? "\"" + keyStore.toString().replace("\\", "\\\\") + "\"" : "null")
            + ", \"keyStorePassword\": \"" + STORE_PASSWORD + "\"}, \"auth\": {\"passwordHash\": "
            + (passwordHash == null ? "null" : "\"" + passwordHash + "\"") + "}}";
    }

    private static HttpClient httpsClient() throws Exception {
        KeyStore trust = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(trustStore)) {
            trust.load(in, STORE_PASSWORD.toCharArray());
        }
        TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tmf.init(trust);
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(null, tmf.getTrustManagers(), null);
        return HttpClient.newBuilder().sslContext(context).connectTimeout(Duration.ofSeconds(5)).build();
    }

    private static HttpResponse<String> send(HttpClient client, URI base, String method, String path, String body,
                                             String cookie) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(base.resolve(path)).header("X-Bridge-Request", "1")
            .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        if (cookie != null) {
            builder.header("Cookie", cookie);
        }
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String login(HttpClient client, URI base, String password) throws Exception {
        HttpResponse<String> response = send(client, base, "POST", "/api/login", "{\"password\":\"" + password + "\"}", null);
        assertEquals(200, response.statusCode(), response.body());
        String setCookie = response.headers().firstValue("Set-Cookie").orElseThrow();
        return setCookie.substring(0, setCookie.indexOf(';'));
    }

    @Test
    void refusedWithoutPassword() throws Exception {
        settings(remote(false, true, null));
        ConfigException e = assertThrows(ConfigException.class, () -> Bridge.start(dir, -1));
        assertTrue(e.getMessage().contains("set-password"), e.getMessage());
    }

    @Test
    void refusedWithoutKeyStoreUnlessHttpIsAllowed() throws Exception {
        settings(remote(false, false, hash));
        ConfigException e = assertThrows(ConfigException.class, () -> Bridge.start(dir, -1));
        assertTrue(e.getMessage().contains("keyStore") && e.getMessage().contains("allowHttp"), e.getMessage());
    }

    @Test
    void refusedToListenBeyondLoopbackWhileRemoteIsOff() throws Exception {
        settings("{\"http\": {\"port\": 0, \"bind\": \"0.0.0.0\"}}");
        ConfigException e = assertThrows(ConfigException.class, () -> Bridge.start(dir, -1));
        assertTrue(e.getMessage().contains("remote.enabled"), e.getMessage());
    }

    @Test
    void httpsWithLogin() throws Exception {
        settings(remote(false, true, hash));
        try (LogCapture log = LogCapture.start(); Bridge bridge = Bridge.start(dir, -1)) {
            URI base = bridge.uri();
            assertEquals("https", base.getScheme());
            HttpClient client = httpsClient();

            assertEquals(401, send(client, base, "GET", "/api/state", null, null).statusCode());
            assertEquals(401, send(client, base, "GET", "/api/events", null, null).statusCode());
            assertEquals(401, send(client, base, "POST", "/api/bridge/pause", null, null).statusCode());
            HttpResponse<String> page = send(client, base, "GET", "/", null, null);
            assertEquals(302, page.statusCode());
            assertEquals("/login", page.headers().firstValue("Location").orElse(""));
            assertEquals(200, send(client, base, "GET", "/login", null, null).statusCode());
            assertEquals(200, send(client, base, "GET", "/ui/login.js", null, null).statusCode());
            assertEquals(401, send(client, base, "GET", "/ui/app.js", null, null).statusCode());

            // Wrong password: 401 and a WARN; the next attempt from this client must wait.
            HttpResponse<String> wrong = send(client, base, "POST", "/api/login", "{\"password\":\"nope\"}", null);
            assertEquals(401, wrong.statusCode());
            assertTrue(log.lines("WARN").stream().anyMatch(l -> l.contains("failed login")), log.text());
            HttpResponse<String> tooSoon = send(client, base, "POST", "/api/login", "{\"password\":\"" + PASSWORD + "\"}", null);
            assertEquals(429, tooSoon.statusCode());
            assertTrue(Integer.parseInt(tooSoon.headers().firstValue("Retry-After").orElse("0")) >= 1);
            Thread.sleep(1100);

            HttpResponse<String> ok = send(client, base, "POST", "/api/login", "{\"password\":\"" + PASSWORD + "\"}", null);
            assertEquals(200, ok.statusCode(), ok.body());
            String setCookie = ok.headers().firstValue("Set-Cookie").orElseThrow();
            assertTrue(setCookie.contains("HttpOnly") && setCookie.contains("Secure") && setCookie.contains("SameSite=Strict"),
                setCookie);
            String cookie = setCookie.substring(0, setCookie.indexOf(';'));
            assertEquals(200, send(client, base, "GET", "/api/state", null, cookie).statusCode());
            assertEquals(200, send(client, base, "GET", "/", null, cookie).statusCode());
            assertFalse(log.text().contains(PASSWORD), log.text());

            // A changed password ends every session.
            new SettingsStore(dir).save(new SettingsStore(dir).load().withPasswordHash(Passwords.hash("another-one".toCharArray())));
            assertEquals(401, send(client, base, "GET", "/api/state", null, cookie).statusCode());

            // Logout.
            String second = login(client, base, "another-one");
            assertEquals(204, send(client, base, "POST", "/api/logout", null, second).statusCode());
            assertEquals(401, send(client, base, "GET", "/api/state", null, second).statusCode());
        }
    }

    @Test
    void allowHttpIsAWarnedDowngradeAndRelaxesTheHostCheck() throws Exception {
        settings(remote(true, false, hash));
        try (LogCapture log = LogCapture.start(); Bridge bridge = Bridge.start(dir, -1)) {
            assertEquals("http", bridge.uri().getScheme());
            assertTrue(log.lines("WARN").stream().anyMatch(l -> l.contains("without HTTPS")), log.text());
            HttpClient client = HttpClient.newHttpClient();
            String cookie = login(client, bridge.uri(), PASSWORD);
            String setCookie = send(client, bridge.uri(), "POST", "/api/login", "{\"password\":\"" + PASSWORD + "\"}", null)
                .headers().firstValue("Set-Cookie").orElseThrow();
            assertFalse(setCookie.contains("Secure"), "a Secure cookie would never come back over HTTP: " + setCookie);
            // A foreign Host is accepted when remote access is on (it is refused with 421 when off).
            assertEquals(200, rawGet(bridge.uri(), "bridge.example:8085", cookie));
        }
    }

    @Test
    void foreignHostRefusedWhenRemoteIsOff() throws Exception {
        try (Bridge bridge = Bridge.start(dir, 0)) {
            assertEquals(421, rawGet(bridge.uri(), "bridge.example:8085", null));
        }
    }

    private static int rawGet(URI base, String host, String cookie) throws Exception {
        try (Socket socket = new Socket(base.getHost(), base.getPort())) {
            OutputStream out = socket.getOutputStream();
            out.write(("GET /api/state HTTP/1.1\r\nHost: " + host + "\r\n" + (cookie == null ? "" : "Cookie: " + cookie + "\r\n")
                + "Connection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            out.flush();
            String status = new String(socket.getInputStream().readNBytes(12), StandardCharsets.US_ASCII);
            return Integer.parseInt(status.substring(9, 12));
        }
    }

    @Test
    void sessionsExpireAfterInactivityAndTheDelayGrows() {
        Instant[] now = {Instant.parse("2026-10-25T10:00:00Z")};
        Clock clock = new Clock() {
            @Override
            public ZoneOffset getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return now[0];
            }
        };
        Sessions sessions = new Sessions(Duration.ofMinutes(10), clock);
        String token = sessions.create();
        now[0] = now[0].plus(Duration.ofMinutes(9));
        assertTrue(sessions.valid(token), "used within the timeout");
        now[0] = now[0].plus(Duration.ofMinutes(9));
        assertTrue(sessions.valid(token), "activity extends it");
        now[0] = now[0].plus(Duration.ofMinutes(11));
        assertFalse(sessions.valid(token), "expired after inactivity");
        assertFalse(sessions.valid("made-up"));

        assertEquals(Duration.ofSeconds(1), LoginApi.delay(1));
        assertEquals(Duration.ofSeconds(2), LoginApi.delay(2));
        assertEquals(Duration.ofSeconds(16), LoginApi.delay(5));
        assertEquals(Duration.ofSeconds(30), LoginApi.delay(6));
        assertEquals(Duration.ofSeconds(30), LoginApi.delay(100));
    }

    @Test
    void settingsPrintNoSecrets() {
        Settings s = new Settings(null, null, new Settings.Tls("k.p12", "store-secret", null), new Settings.Auth("hash-value", null));
        assertFalse(s.toString().contains("store-secret") || s.toString().contains("hash-value"), s.toString());
    }
}
