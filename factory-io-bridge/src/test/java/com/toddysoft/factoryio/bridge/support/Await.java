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

package com.toddysoft.factoryio.bridge.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.toddysoft.factoryio.bridge.Bridge;

import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/** Waiting for asynchronous effects, and a few API conveniences for engine tests. */
public final class Await {

    private static final ObjectMapper JSON = new ObjectMapper();

    private Await() {
    }

    /** Polls the condition every few milliseconds; fails with the description after the timeout. */
    public static void until(String what, BooleanSupplier condition, Duration timeout) {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("timed out after " + timeout + " waiting for: " + what);
            }
            try {
                Thread.sleep(2);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError("interrupted while waiting for: " + what);
            }
        }
    }

    public static void until(String what, BooleanSupplier condition) {
        until(what, condition, Duration.ofSeconds(10));
    }

    /** Waits until the supplier returns a non-null value. */
    public static <T> T value(String what, Supplier<T> supplier) {
        Object[] holder = new Object[1];
        until(what, () -> (holder[0] = supplier.get()) != null);
        @SuppressWarnings("unchecked")
        T result = (T) holder[0];
        return result;
    }

    public static JsonNode json(HttpResponse<String> response) {
        try {
            return JSON.readTree(response.body());
        } catch (Exception e) {
            throw new AssertionError("not JSON: " + response.body(), e);
        }
    }

    /** Creates a connection through the API and returns its id. */
    public static String connection(Fixtures.Api api, String name, String role, String connectionString) throws Exception {
        HttpResponse<String> response = api.post("/api/connections", JSON.writeValueAsString(
            java.util.Map.of("name", name, "role", role, "connectionString", connectionString)));
        if (response.statusCode() != 201) {
            throw new AssertionError("creating connection " + name + ": " + response.statusCode() + " " + response.body());
        }
        return json(response).get("id").asText();
    }

    /** Creates a mapping through the API and returns the response. */
    public static HttpResponse<String> mapping(Fixtures.Api api, String sourceConnection, String sourceAddress,
                                               String targetConnection, String targetAddress) throws Exception {
        return api.post("/api/mappings", JSON.writeValueAsString(java.util.Map.of(
            "source", java.util.Map.of("connectionId", sourceConnection, "address", sourceAddress),
            "target", java.util.Map.of("connectionId", targetConnection, "address", targetAddress))));
    }

    /** Waits until the connection is connected and its tags are listed. */
    public static void connected(Bridge bridge, String connectionId) {
        until("connection " + connectionId + " connected", () -> bridge.state().connection(connectionId)
            .map(s -> s.status() == com.toddysoft.factoryio.bridge.state.ConnectionState.Status.CONNECTED).orElse(false));
    }

    /** The status of a mapping as a string, or {@code null}. */
    public static String mappingStatus(Bridge bridge, String mappingId) {
        return bridge.state().mapping(mappingId).map(s -> s.status().name()).orElse(null);
    }
}
