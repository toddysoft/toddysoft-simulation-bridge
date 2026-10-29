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

package com.toddysoft.bridge.factoryio.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import java.util.stream.Stream;

/** Reads the bridge's event stream ({@code /api/events}) for tests. */
public final class EventStream implements AutoCloseable {

    /** One server-sent event. */
    public record Event(String type, JsonNode data) {
    }

    private static final ObjectMapper JSON = new ObjectMapper();
    private final LinkedBlockingQueue<Event> events = new LinkedBlockingQueue<>();
    private final CompletableFuture<HttpResponse<Stream<String>>> response;
    private volatile Stream<String> lines;

    public EventStream(URI base) {
        HttpClient client = HttpClient.newHttpClient();
        response = client.sendAsync(HttpRequest.newBuilder(base.resolve("/api/events")).GET().build(),
            HttpResponse.BodyHandlers.ofLines());
        response.thenAccept(r -> {
            lines = r.body();
            String[] type = {null};
            StringBuilder data = new StringBuilder();
            try {
                lines.forEach(line -> {
                    if (line.startsWith("event:")) {
                        type[0] = line.substring(6).trim();
                    } else if (line.startsWith("data:")) {
                        data.append(line.substring(5).trim());
                    } else if (line.isEmpty() && type[0] != null) {
                        try {
                            events.add(new Event(type[0], JSON.readTree(data.toString())));
                        } catch (Exception e) {
                            events.add(new Event("unparseable", null));
                        }
                        type[0] = null;
                        data.setLength(0);
                    }
                });
            } catch (RuntimeException ignored) {
                // closed
            }
        });
    }

    /** Waits for the next event matching the condition (skipping others). */
    public Event await(Predicate<Event> condition, Duration timeout) throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (true) {
            long left = deadline - System.nanoTime();
            Event event = left <= 0 ? null : events.poll(left, TimeUnit.NANOSECONDS);
            if (event == null) {
                throw new AssertionError("no matching event within " + timeout);
            }
            if (condition.test(event)) {
                return event;
            }
        }
    }

    public Event await(String type, Duration timeout) throws InterruptedException {
        return await(e -> e.type().equals(type), timeout);
    }

    @Override
    public void close() {
        Stream<String> l = lines;
        if (l != null) {
            l.close();
        }
        response.cancel(true);
    }
}
