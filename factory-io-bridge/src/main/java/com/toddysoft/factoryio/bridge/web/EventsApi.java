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
import com.toddysoft.factoryio.bridge.config.Json;
import com.toddysoft.factoryio.bridge.state.MappingState;
import com.toddysoft.factoryio.bridge.state.StateEvent;
import com.toddysoft.factoryio.bridge.state.StateStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * {@code GET /api/events}: the UI's live view as Server-Sent Events (research R1). Starts with a
 * {@code snapshot}; then {@code connection}, {@code tags}, {@code bridge} and {@code config} events as
 * they happen, and the changed mapping states as one {@code values} event and the changed values of the
 * tags read for display as one {@code tagValues} event every 250 ms (FR-017: at least twice a second). One virtual thread per open window; a client that has gone away is noticed on the
 * next write (at the latest the 15-second heartbeat) and its listener removed.
 */
final class EventsApi {

    private static final Logger LOGGER = LoggerFactory.getLogger(EventsApi.class);
    private static final long BATCH_MS = 250;
    private static final long HEARTBEAT_MS = 15_000;

    private final StateStore state;
    private final StateApi stateApi;

    EventsApi(StateStore state, StateApi stateApi) {
        this.state = state;
        this.stateApi = stateApi;
    }

    void register(Server server) {
        server.raw("GET", "/api/events", this::stream);
    }

    private void stream(HttpExchange exchange) throws IOException {
        LinkedBlockingQueue<StateEvent> queue = new LinkedBlockingQueue<>(100_000);
        Consumer<StateEvent> listener = event -> {
            if (!queue.offer(event)) {
                LOGGER.debug("event queue of a client full; dropping events");
            }
        };
        state.addListener(listener);
        exchange.getResponseHeaders().set("Content-Type", "text/event-stream; charset=utf-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        exchange.sendResponseHeaders(200, 0);
        try (OutputStream out = exchange.getResponseBody()) {
            send(out, "snapshot", stateApi.snapshot());
            long lastWrite = System.currentTimeMillis();
            while (!Thread.currentThread().isInterrupted()) {
                StateEvent first = queue.poll(BATCH_MS, TimeUnit.MILLISECONDS);
                List<StateEvent> batch = new ArrayList<>();
                if (first != null) {
                    batch.add(first);
                    queue.drainTo(batch);
                }
                Map<String, Object> mappings = new LinkedHashMap<>();
                Map<String, Object> tagValues = new LinkedHashMap<>();
                Map<String, StateEvent> others = new LinkedHashMap<>();
                for (StateEvent event : batch) {
                    if (event.type().equals("tagValue")) {
                        tagValues.put(event.id(), event.payload());
                    } else if (event.type().equals("mapping")) {
                        if (event.payload() instanceof MappingState m) {
                            mappings.put(event.id(), m);
                        } else {
                            mappings.put(event.id(), Map.of("mappingId", event.id(), "removed", true));
                        }
                    } else {
                        others.put(event.type() + "|" + event.id(), event);
                    }
                }
                for (StateEvent event : others.values()) {
                    send(out, event.type(), event.payload() == null ? Map.of("id", String.valueOf(event.id()), "removed", true)
                        : event.payload());
                }
                if (!mappings.isEmpty()) {
                    send(out, "values", new ArrayList<>(mappings.values()));
                }
                if (!tagValues.isEmpty()) {
                    send(out, "tagValues", new ArrayList<>(tagValues.values()));
                }
                if (!batch.isEmpty()) {
                    lastWrite = System.currentTimeMillis();
                } else if (System.currentTimeMillis() - lastWrite > HEARTBEAT_MS) {
                    out.write(": heartbeat\n\n".getBytes(StandardCharsets.UTF_8));
                    out.flush();
                    lastWrite = System.currentTimeMillis();
                }
                if (!batch.isEmpty()) {
                    // Wait out the rest of the batch window so value events stay coalesced.
                    Thread.sleep(BATCH_MS);
                }
            }
        } catch (IOException e) {
            LOGGER.debug("event stream closed: {}", e.toString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            state.removeListener(listener);
        }
    }

    private static void send(OutputStream out, String type, Object data) throws IOException {
        byte[] json = Json.MAPPER.writer().without(com.fasterxml.jackson.databind.SerializationFeature.INDENT_OUTPUT)
            .writeValueAsBytes(data);
        out.write(("event: " + type + "\ndata: ").getBytes(StandardCharsets.UTF_8));
        out.write(json);
        out.write("\n\n".getBytes(StandardCharsets.UTF_8));
        out.flush();
    }
}
