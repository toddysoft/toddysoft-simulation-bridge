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

package com.toddysoft.simulationbridge.support;

import com.toddysoft.simulationbridge.Bridge;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

/** Test helpers: a running bridge on an ephemeral port in a temporary data directory, and an HTTP client. */
public final class Fixtures {

    private Fixtures() {
    }

    /** A bridge with its data in {@code dataDir}, listening on an ephemeral loopback port. */
    public static Bridge startBridge(Path dataDir) throws Exception {
        Files.createDirectories(dataDir);
        return Bridge.start(dataDir, 0);
    }

    /** A client for the bridge's API: JSON, the request header the API requires for changes. */
    public static final class Api {
        private final URI base;
        private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

        public Api(URI base) {
            this.base = base;
        }

        public URI base() {
            return base;
        }

        public HttpResponse<String> get(String path) throws Exception {
            return client.send(HttpRequest.newBuilder(base.resolve(path)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        }

        public HttpResponse<String> send(String method, String path, String json) throws Exception {
            HttpRequest.Builder builder = HttpRequest.newBuilder(base.resolve(path))
                .header("X-Bridge-Request", "1")
                .header("Content-Type", "application/json")
                .method(method, json == null ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(json));
            return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        }

        public HttpResponse<String> post(String path, String json) throws Exception {
            return send("POST", path, json);
        }

        public HttpResponse<String> put(String path, String json) throws Exception {
            return send("PUT", path, json);
        }

        public HttpResponse<String> delete(String path) throws Exception {
            return send("DELETE", path, null);
        }

        public HttpClient client() {
            return client;
        }
    }
}
