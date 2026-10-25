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

import com.sun.net.httpserver.HttpExchange;
import com.toddysoft.factoryio.bridge.config.ConfigException;
import com.toddysoft.factoryio.bridge.config.Settings;
import com.toddysoft.factoryio.bridge.config.SettingsStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Clock;
import java.time.Duration;
import java.util.Set;

/**
 * Requires a login session for everything except the login page and its files when remote access is
 * enabled (FR-024a). The password hash is re-read when {@code settings.json} changes, and a changed
 * password ends every session. Thread-safe.
 */
public final class Auth implements Server.Authenticator {

    static final String COOKIE = "bridge-session";
    private static final Logger LOGGER = LoggerFactory.getLogger(Auth.class);
    private static final Set<String> OPEN = Set.of("/login", "/login.html", "/ui/login.js", "/ui/app.css", "/api/login");

    private final SettingsStore store;
    private final Path file;
    private final Sessions sessions;
    private volatile String passwordHash;
    private volatile FileTime seen;

    public Auth(Path dataDir, Settings settings) {
        this.store = new SettingsStore(dataDir);
        this.file = dataDir.resolve(SettingsStore.FILE_NAME);
        this.sessions = new Sessions(Duration.ofMinutes(settings.auth().sessionTimeoutMinutes()), Clock.systemUTC());
        this.passwordHash = settings.auth().passwordHash();
        this.seen = modified();
    }

    @Override
    public void check(HttpExchange exchange, String path) {
        refresh();
        if (OPEN.contains(path) || sessions.valid(token(exchange))) {
            return;
        }
        if (exchange.getRequestMethod().equals("GET") && !path.startsWith("/api/") && !path.startsWith("/ui/")) {
            exchange.getResponseHeaders().set("Location", "/login");
            throw new ApiError(302, "login", "login required");
        }
        throw new ApiError(401, "unauthorized", "login required");
    }

    boolean verify(char[] password) {
        refresh();
        return Passwords.verify(password, passwordHash);
    }

    String login() {
        return sessions.create();
    }

    void logout(HttpExchange exchange) {
        sessions.remove(token(exchange));
    }

    static String token(HttpExchange exchange) {
        for (String header : exchange.getRequestHeaders().getOrDefault("Cookie", java.util.List.of())) {
            for (String part : header.split(";")) {
                String[] kv = part.trim().split("=", 2);
                if (kv.length == 2 && kv[0].equals(COOKIE)) {
                    return kv[1];
                }
            }
        }
        return null;
    }

    /** Picks up a password set while the bridge runs; a changed password ends every session. */
    private void refresh() {
        FileTime now = modified();
        if (now == null || now.equals(seen)) {
            return;
        }
        synchronized (this) {
            if (now.equals(seen)) {
                return;
            }
            seen = now;
            try {
                String hash = store.load().auth().passwordHash();
                if (hash != null && !hash.equals(passwordHash)) {
                    passwordHash = hash;
                    sessions.clear();
                    LOGGER.info("the password was changed; all sessions ended");
                }
            } catch (ConfigException e) {
                LOGGER.warn("settings could not be re-read, keeping the current password: {}", e.getMessage());
            }
        }
    }

    private FileTime modified() {
        try {
            return Files.exists(file) ? Files.getLastModifiedTime(file) : null;
        } catch (IOException e) {
            return null;
        }
    }
}
