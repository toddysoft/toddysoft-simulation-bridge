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

import java.io.IOException;
import java.io.InputStream;
import java.util.Map;
import java.util.Optional;

/** The UI's files, served from the bridge's jar ({@code com/toddysoft/factoryio/bridge/web/ui/}). */
final class StaticFiles {

    private static final String ROOT = "/com/toddysoft/factoryio/bridge/web/ui/";
    private static final Map<String, String> TYPES = Map.of(
        "html", "text/html; charset=utf-8",
        "js", "text/javascript; charset=utf-8",
        "css", "text/css; charset=utf-8",
        "svg", "image/svg+xml",
        "png", "image/png",
        "ico", "image/x-icon");

    record File(byte[] content, String contentType) {
    }

    private StaticFiles() {
    }

    /** The file for a request path ({@code /} → {@code index.html}, {@code /ui/x.js} → {@code x.js}). */
    static Optional<File> find(String path) throws IOException {
        String name;
        if (path.equals("/") || path.equals("/index.html")) {
            name = "index.html";
        } else if (path.equals("/login") || path.equals("/login.html")) {
            name = "login.html";
        } else if (path.startsWith("/ui/")) {
            name = path.substring("/ui/".length());
        } else {
            return Optional.empty();
        }
        if (name.isEmpty() || name.contains("..") || name.contains("\\") || name.startsWith("/")
            || !name.matches("[A-Za-z0-9._/-]+")) {
            return Optional.empty();
        }
        String extension = name.contains(".") ? name.substring(name.lastIndexOf('.') + 1) : "";
        String type = TYPES.get(extension);
        if (type == null) {
            return Optional.empty();
        }
        try (InputStream in = StaticFiles.class.getResourceAsStream(ROOT + name)) {
            if (in == null) {
                return Optional.empty();
            }
            return Optional.of(new File(in.readAllBytes(), type));
        }
    }
}
