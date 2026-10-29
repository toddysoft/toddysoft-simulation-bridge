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
package com.toddysoft.bridge.factoryio.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpsExchange;
import com.toddysoft.bridge.factoryio.config.Json;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * {@code POST /api/login} and {@code /api/logout}. After a wrong password the client (by address) must
 * wait before the next attempt: 1 s, doubling per further failure, at most 30 s; attempts during the wait
 * are answered 429. Every failure is logged as a warning; the password never is.
 */
final class LoginApi {

    private static final Logger LOGGER = LoggerFactory.getLogger(LoginApi.class);
    private static final Duration MAX_DELAY = Duration.ofSeconds(30);

    private record Failures(int count, Instant retryAt) {
    }

    private final Auth auth;
    private final Map<String, Failures> failures = new ConcurrentHashMap<>();

    LoginApi(Auth auth) {
        this.auth = auth;
    }

    void register(Server server) {
        server.raw("POST", "/api/login", this::login);
        server.raw("POST", "/api/logout", this::logout);
    }

    /** The wait after the n-th failure in a row. */
    static Duration delay(int failures) {
        if (failures >= 6) {
            return MAX_DELAY;
        }
        Duration d = Duration.ofSeconds(1L << (failures - 1));
        return d.compareTo(MAX_DELAY) > 0 ? MAX_DELAY : d;
    }

    private void login(HttpExchange exchange) throws Exception {
        String client = exchange.getRemoteAddress().getAddress().getHostAddress();
        Failures before = failures.get(client);
        Instant now = Instant.now();
        if (before != null && now.isBefore(before.retryAt())) {
            long seconds = Math.max(1, Duration.between(now, before.retryAt()).toMillis() / 1000 + 1);
            exchange.getResponseHeaders().set("Retry-After", Long.toString(seconds));
            Server.writeJson(exchange, 429, Map.of("error", "too-many-attempts",
                "message", "wait " + seconds + " s before the next attempt"));
            return;
        }
        JsonNode body = Json.MAPPER.readTree(exchange.getRequestBody().readAllBytes());
        char[] password = body != null && body.hasNonNull("password") ? body.get("password").asText().toCharArray() : new char[0];
        boolean ok;
        try {
            ok = password.length > 0 && auth.verify(password);
        } finally {
            Arrays.fill(password, '\0');
        }
        if (!ok) {
            int count = before == null ? 1 : before.count() + 1;
            Duration wait = delay(count);
            failures.put(client, new Failures(count, Instant.now().plus(wait)));
            LOGGER.warn("failed login from {} ({} in a row; next attempt in {} s)", client, count, wait.toSeconds());
            Server.writeJson(exchange, 401, Map.of("error", "unauthorized", "message", "wrong password"));
            return;
        }
        failures.remove(client);
        String token = auth.login();
        exchange.getResponseHeaders().add("Set-Cookie", cookie(exchange, token, -1));
        LOGGER.info("login from {}", client);
        Server.writeJson(exchange, 200, Map.of("ok", true));
    }

    private void logout(HttpExchange exchange) throws Exception {
        auth.logout(exchange);
        exchange.getResponseHeaders().add("Set-Cookie", cookie(exchange, "", 0));
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.sendResponseHeaders(204, -1);
    }

    /** {@code Secure} only over HTTPS: browsers would never send it back over HTTP (allowHttp). */
    private static String cookie(HttpExchange exchange, String value, int maxAge) {
        return Auth.COOKIE + "=" + value + "; Path=/; HttpOnly; SameSite=Strict"
            + (exchange instanceof HttpsExchange ? "; Secure" : "") + (maxAge >= 0 ? "; Max-Age=" + maxAge : "");
    }
}
