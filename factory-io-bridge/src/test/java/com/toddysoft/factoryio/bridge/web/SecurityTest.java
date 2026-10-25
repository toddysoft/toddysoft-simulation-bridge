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

package com.toddysoft.factoryio.bridge.web;

import com.toddysoft.factoryio.bridge.Bridge;
import com.toddysoft.factoryio.bridge.support.Fixtures;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Local-only access and protection against other web pages (research R8, contracts/http-api.md). */
class SecurityTest {

    @TempDir
    Path dir;
    private Bridge bridge;
    private Fixtures.Api api;

    @BeforeEach
    void start() throws Exception {
        bridge = Fixtures.startBridge(dir);
        api = new Fixtures.Api(bridge.uri());
    }

    @AfterEach
    void stop() {
        bridge.close();
    }

    @Test
    void bindsToLoopbackByDefault() {
        assertTrue(bridge.address().getAddress().isLoopbackAddress(), bridge.address().toString());
        assertEquals("127.0.0.1", bridge.uri().getHost());
    }

    /** Raw request, because the JDK client does not let us set another Host header. */
    private String raw(String request) throws Exception {
        try (Socket socket = new Socket(bridge.address().getAddress(), bridge.address().getPort())) {
            OutputStream out = socket.getOutputStream();
            out.write(request.getBytes(StandardCharsets.US_ASCII));
            out.flush();
            InputStream in = socket.getInputStream();
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void foreignHostIsRefused() throws Exception {
        String answer = raw("GET /api/state HTTP/1.1\r\nHost: evil.example:8085\r\nConnection: close\r\n\r\n");
        assertTrue(answer.startsWith("HTTP/1.1 421"), answer);
        String ok = raw("GET / HTTP/1.1\r\nHost: localhost:" + bridge.address().getPort() + "\r\nConnection: close\r\n\r\n");
        assertTrue(ok.startsWith("HTTP/1.1 200"), ok);
        String v6 = raw("GET / HTTP/1.1\r\nHost: [::1]:" + bridge.address().getPort() + "\r\nConnection: close\r\n\r\n");
        assertTrue(v6.startsWith("HTTP/1.1 200"), v6);
    }

    @Test
    void changesNeedTheRequestHeader() throws Exception {
        HttpResponse<String> without = api.client().send(HttpRequest.newBuilder(bridge.uri().resolve("/api/nothing"))
            .POST(HttpRequest.BodyPublishers.ofString("{}")).build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(403, without.statusCode(), without.body());
        assertTrue(without.body().contains("X-Bridge-Request"), without.body());
        assertEquals(404, api.post("/api/nothing", "{}").statusCode(), "with the header the request is routed");
    }

    @Test
    void foreignOriginIsRefused() throws Exception {
        HttpResponse<String> response = api.client().send(HttpRequest.newBuilder(bridge.uri().resolve("/api/nothing"))
            .header("X-Bridge-Request", "1").header("Origin", "https://evil.example")
            .POST(HttpRequest.BodyPublishers.ofString("{}")).build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(403, response.statusCode(), response.body());
        HttpResponse<String> own = api.client().send(HttpRequest.newBuilder(bridge.uri().resolve("/api/nothing"))
            .header("X-Bridge-Request", "1").header("Origin", "http://127.0.0.1:" + bridge.address().getPort())
            .POST(HttpRequest.BodyPublishers.ofString("{}")).build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(404, own.statusCode(), own.body());
    }

    @Test
    void noCorsHeadersEver() throws Exception {
        for (String method : new String[] {"GET", "OPTIONS"}) {
            HttpResponse<String> response = api.client().send(HttpRequest.newBuilder(bridge.uri().resolve("/"))
                .header("Origin", "https://evil.example").header("Access-Control-Request-Method", "PUT")
                .method(method, HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
            assertFalse(response.headers().map().keySet().stream().anyMatch(h -> h.toLowerCase().startsWith("access-control")),
                method + " " + response.headers().map());
        }
    }

    @Test
    void staticFilesCarryAContentSecurityPolicy() throws Exception {
        HttpResponse<String> index = api.get("/");
        assertEquals(200, index.statusCode());
        assertTrue(index.headers().firstValue("Content-Type").orElse("").startsWith("text/html"));
        assertEquals("default-src 'self'", index.headers().firstValue("Content-Security-Policy").orElse(""));
        assertEquals("nosniff", index.headers().firstValue("X-Content-Type-Options").orElse(""));
        assertEquals(404, api.get("/ui/does-not-exist.js").statusCode());
        assertEquals(404, api.get("/ui/../../../etc/passwd").statusCode());
    }

    @Test
    void errorsAreJson() throws Exception {
        HttpResponse<String> response = api.post("/api/nothing", "{}");
        assertTrue(response.headers().firstValue("Content-Type").orElse("").startsWith("application/json"));
        assertTrue(response.body().contains("\"error\""), response.body());
        assertTrue(response.body().contains("\"message\""), response.body());
    }
}
