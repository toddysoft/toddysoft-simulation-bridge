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

package com.toddysoft.factoryio.web.fake;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;

import javax.net.ssl.SSLContext;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A stand-in for Factory I/O's Web API, answering like the server observed on 2026-10-24/25 (see the
 * spec's Web API Contract): capitalized {@code type}/{@code kind}, per-item errors with HTTP 200,
 * {@code Connection: close}; {@code values-release} takes a list of ids and releases a force only;
 * {@code values-alwayson}/{@code -alwaysoff} take {@code [{id, value}]}, {@code true} switching the
 * fault on and {@code false} off; a forced or faulted tag reads its forced or fault value; an unknown
 * id is {@code {id, code: 404, error: "Tag with id '…' not found."}}, and an item of another shape is
 * reported for the empty id. It listens on an ephemeral loopback port and offers hooks to delay
 * answers, fail with an HTTP status, send malformed JSON, change ids (a Factory I/O restart),
 * remove tags and record requests.
 */
public final class FakeFactoryIo implements AutoCloseable {

    /** A tag definition as the server reports it ({@code type}: Bit/Int/Float, {@code kind}: Input/Output). */
    public record FakeTag(String name, String id, int address, String type, String kind) {

        FakeTag withId(String newId) {
            return new FakeTag(name, newId, address, type, kind);
        }

        /** Identity independent of the id: kind, type and address. */
        public String key() {
            return kind + "/" + type + "/" + address;
        }
    }

    /** A tag of the fixture with its recorded value. */
    public record FixtureTag(FakeTag tag, Object value) {
    }

    /** One request as received. */
    public record Request(String method, String path, String body) {
    }

    /** Forced and fault state of one tag (Web API extras). */
    public static final class Status {
        public volatile boolean forced;
        public volatile Object forcedValue;
        public volatile boolean openCircuit;
        public volatile boolean shortCircuit;
    }

    /** Keeps values in memory, keyed by kind/type/address so they survive an id change. */
    public static final class InMemoryTagStore implements TagStore {
        private final Map<String, Object> values = new ConcurrentHashMap<>();

        @Override
        public Object get(FakeTag tag) {
            return values.getOrDefault(tag.key(), defaultValue(tag.type()));
        }

        @Override
        public void set(FakeTag tag, Object value) {
            values.put(tag.key(), value);
        }
    }

    public static final String FIXTURE = "/fixtures/filling-tank-tags.json";

    private static final ObjectMapper JSON = new ObjectMapper();

    private final HttpServer server;
    private final ExecutorService executor;
    private final TagStore store;
    private final List<FakeTag> tags = new CopyOnWriteArrayList<>();
    private final Map<String, Status> status = new ConcurrentHashMap<>();
    private final List<Request> requests = Collections.synchronizedList(new ArrayList<>());
    private final boolean https;
    private volatile Duration delay = Duration.ZERO;
    private volatile int failStatus;
    private volatile boolean malformed;
    private volatile boolean keepAlive;
    private static final String EMPTY_ID = "00000000-0000-0000-0000-000000000000";
    private volatile String unknownIdError = "Tag with id '%s' not found.";
    private final AtomicInteger requestCount = new AtomicInteger();

    private FakeFactoryIo(TagStore store, SSLContext sslContext) {
        this.store = store;
        this.https = sslContext != null;
        try {
            InetSocketAddress address = new InetSocketAddress(InetAddress.getLoopbackAddress(), 0);
            if (sslContext == null) {
                server = HttpServer.create(address, 0);
            } else {
                HttpsServer httpsServer = HttpsServer.create(address, 0);
                httpsServer.setHttpsConfigurator(new HttpsConfigurator(sslContext));
                server = httpsServer;
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        executor = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "fake-factory-io");
            t.setDaemon(true);
            return t;
        });
        server.setExecutor(executor);
        server.createContext("/", this::handle);
        loadFixture();
        server.start();
    }

    /** Starts a plain HTTP fake with the Filling Tank tags and in-memory values. */
    public static FakeFactoryIo start() {
        return new FakeFactoryIo(new InMemoryTagStore(), null);
    }

    /** Starts a plain HTTP fake whose values live in the given store. */
    public static FakeFactoryIo start(TagStore store) {
        return new FakeFactoryIo(store, null);
    }

    /** Starts an HTTPS fake using the given server context. */
    public static FakeFactoryIo startHttps(SSLContext sslContext) {
        return new FakeFactoryIo(new InMemoryTagStore(), Objects.requireNonNull(sslContext));
    }

    private void loadFixture() {
        for (FixtureTag entry : fixture()) {
            tags.add(entry.tag());
            status.put(entry.tag().key(), new Status());
            store.set(entry.tag(), entry.value());
        }
    }

    /** The Filling Tank tags as observed on 2026-10-24, with their values. */
    public static List<FixtureTag> fixture() {
        try (InputStream in = FakeFactoryIo.class.getResourceAsStream(FIXTURE)) {
            JsonNode root = JSON.readTree(Objects.requireNonNull(in, FIXTURE));
            List<FixtureTag> result = new ArrayList<>();
            for (JsonNode node : root) {
                FakeTag tag = new FakeTag(node.get("name").asText(), node.get("id").asText(),
                    node.get("address").asInt(), node.get("type").asText(), node.get("kind").asText());
                result.add(new FixtureTag(tag, fromJson(tag.type(), node.get("value"))));
            }
            return result;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public int port() {
        return server.getAddress().getPort();
    }

    /** {@code factory-io-web://127.0.0.1:<port>} (or {@code factory-io-web:https://...}). */
    public String connectionString() {
        return (https ? "factory-io-web:https://" : "factory-io-web://") + "127.0.0.1:" + port();
    }

    /** {@link #connectionString()} with the given parameters appended ({@code a=b&c=d}). */
    public String connectionString(String params) {
        return connectionString() + "?" + params;
    }

    // ---------------------------------------------------------------------------------------------
    // Scene manipulation and hooks
    // ---------------------------------------------------------------------------------------------

    public List<FakeTag> tags() {
        return List.copyOf(tags);
    }

    public FakeTag tag(String name) {
        return tags.stream().filter(t -> t.name().equals(name)).findFirst()
            .orElseThrow(() -> new IllegalArgumentException("no tag " + name));
    }

    public Optional<FakeTag> tagById(String id) {
        return tags.stream().filter(t -> t.id().equals(id)).findFirst();
    }

    /** The value of the tag with that name, as the scene holds it. */
    public Object value(String name) {
        return store.get(tag(name));
    }

    /** Sets a value as the scene would (inputs included). */
    public void setValue(String name, Object value) {
        FakeTag tag = tag(name);
        store.set(tag, coerce(tag.type(), value));
    }

    public Status status(String name) {
        return status.get(tag(name).key());
    }

    /** Delays every answer by the given time. */
    public void delay(Duration delay) {
        this.delay = delay;
    }

    /** Answers every request with this HTTP status (0 = normal behaviour). */
    public void failWith(int httpStatus) {
        this.failStatus = httpStatus;
    }

    /**
     * Keeps connections open instead of answering {@code Connection: close} like Factory I/O. Only for
     * tests that send many thousands of requests, which would otherwise run out of ephemeral ports.
     */
    public void keepAlive(boolean keepAlive) {
        this.keepAlive = keepAlive;
    }

    /** Answers with invalid JSON. */
    public void malformedJson(boolean malformed) {
        this.malformed = malformed;
    }

    /** Gives every tag a new id, as a restart of Factory I/O would. */
    public void changeIds() {
        tags.replaceAll(t -> t.withId(UUID.randomUUID().toString()));
    }

    /** Removes a tag from the scene. */
    public void removeTag(String name) {
        tags.remove(tag(name));
    }

    /** Adds a tag (for duplicate-name scenarios). */
    public FakeTag addTag(String name, int address, String type, String kind, Object value) {
        FakeTag tag = new FakeTag(name, UUID.randomUUID().toString(), address, type, kind);
        tags.add(tag);
        status.put(tag.key(), new Status());
        store.set(tag, coerce(type, value));
        return tag;
    }

    /** The {@code error} text for a PUT to an unknown id; {@code %s} is replaced by the id. */
    public void unknownIdError(String error) {
        this.unknownIdError = error;
    }

    public List<Request> requests() {
        synchronized (requests) {
            return List.copyOf(requests);
        }
    }

    public void clearRequests() {
        requests.clear();
    }

    public int requestCount() {
        return requestCount.get();
    }

    @Override
    public void close() {
        server.stop(0);
        executor.shutdownNow();
    }

    // ---------------------------------------------------------------------------------------------
    // HTTP
    // ---------------------------------------------------------------------------------------------

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            String path = exchange.getRequestURI().getPath();
            String method = exchange.getRequestMethod();
            requests.add(new Request(method, path, body));
            requestCount.incrementAndGet();
            Duration d = delay;
            if (!d.isZero()) {
                try {
                    Thread.sleep(d);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
            exchange.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
            exchange.getResponseHeaders().set("Server", "EmbedIO/3.4.3 (fake)");
            if (!keepAlive) {
                exchange.getResponseHeaders().set("Connection", "close");
            }
            int fail = failStatus;
            if (fail != 0) {
                send(exchange, fail, "text/plain", "failure injected by the test".getBytes(StandardCharsets.UTF_8));
                return;
            }
            JsonNode answer;
            try {
                answer = route(method, path, body);
            } catch (IllegalArgumentException e) {
                send(exchange, 400, "text/plain", e.getMessage().getBytes(StandardCharsets.UTF_8));
                return;
            }
            if (answer == null) {
                send(exchange, 404, "text/plain", "not found".getBytes(StandardCharsets.UTF_8));
                return;
            }
            byte[] bytes = malformed ? "[{\"id\": tru".getBytes(StandardCharsets.UTF_8) : JSON.writeValueAsBytes(answer);
            send(exchange, 200, "application/json; charset=utf-8", bytes);
        }
    }

    private static void send(HttpExchange exchange, int code, String contentType, byte[] bytes) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", contentType);
        exchange.sendResponseHeaders(code, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    private JsonNode route(String method, String path, String body) throws IOException {
        if (method.equals("GET") && path.equals("/api/tags")) {
            return tagList();
        }
        if (method.equals("GET") && path.equals("/api/tag/values")) {
            return values(body);
        }
        if (method.equals("PUT") && path.equals("/api/tag/values")) {
            return write(body, "values");
        }
        if (method.equals("PUT") && path.startsWith("/api/tag/values-")) {
            return write(body, path.substring("/api/tag/".length()));
        }
        return null;
    }

    private ArrayNode tagList() {
        ArrayNode array = JSON.createArrayNode();
        for (FakeTag tag : tags) {
            Status s = status.get(tag.key());
            ObjectNode node = array.addObject();
            node.put("name", tag.name());
            node.put("id", tag.id());
            node.put("address", tag.address());
            node.put("type", tag.type());
            node.put("kind", tag.kind());
            node.set("value", toJson(effectiveValue(tag)));
            node.put("openCircuit", s.openCircuit);
            node.put("shortCircuit", s.shortCircuit);
            node.put("isForced", s.forced);
            node.set("forcedValue", toJson(s.forcedValue == null ? store.get(tag) : s.forcedValue));
        }
        return array;
    }

    private ArrayNode values(String body) throws IOException {
        Set<String> wanted = null;
        if (!body.isBlank()) {
            JsonNode ids = JSON.readTree(body);
            if (!ids.isArray()) {
                throw new IllegalArgumentException("expected an array of ids");
            }
            wanted = new java.util.HashSet<>();
            for (JsonNode id : ids) {
                wanted.add(id.asText());
            }
        }
        ArrayNode array = JSON.createArrayNode();
        for (FakeTag tag : tags) {
            if (wanted == null || wanted.contains(tag.id())) {
                ObjectNode node = array.addObject();
                node.put("id", tag.id());
                node.set("value", toJson(effectiveValue(tag)));
            }
        }
        return array;
    }

    /** What a tag reads: a fault wins over a force, a force over the stored value. */
    private Object effectiveValue(FakeTag tag) {
        Status s = status.get(tag.key());
        if (s.shortCircuit) {
            return Boolean.TRUE;
        }
        if (s.openCircuit) {
            return Boolean.FALSE;
        }
        if (s.forced && s.forcedValue != null) {
            return s.forcedValue;
        }
        return store.get(tag);
    }

    private ArrayNode write(String body, String operation) throws IOException {
        JsonNode items = JSON.readTree(body);
        if (!items.isArray()) {
            throw new IllegalArgumentException("expected an array");
        }
        ArrayNode errors = JSON.createArrayNode();
        boolean idsOnly = operation.equals("values-release");
        for (JsonNode item : items) {
            // Items of the wrong shape deserialize to the empty id on the real server.
            String id = idsOnly ? (item.isTextual() ? item.asText() : EMPTY_ID)
                : (item.isObject() && item.path("id").isTextual() ? item.get("id").asText() : EMPTY_ID);
            Optional<FakeTag> found = tagById(id);
            if (found.isEmpty()) {
                error(errors, id, 404, String.format(unknownIdError, id));
                continue;
            }
            FakeTag tag = found.get();
            Status s = status.get(tag.key());
            switch (operation) {
                case "values" -> {
                    if (tag.kind().equals("Input")) {
                        error(errors, id, 406, "Not allowed to set value of an input tag.");
                        continue;
                    }
                    Object value = fromJson(tag.type(), item.get("value"));
                    if (value == null) {
                        error(errors, id, 400, "Invalid value.");
                        continue;
                    }
                    store.set(tag, value);
                }
                case "values-force" -> {
                    Object value = fromJson(tag.type(), item.get("value"));
                    if (value == null) {
                        error(errors, id, 400, "Invalid value.");
                        continue;
                    }
                    s.forced = true;
                    s.forcedValue = value;
                }
                // Observed: release clears the force only; forcedValue keeps its last value.
                case "values-release" -> s.forced = false;
                case "values-alwayson", "values-alwaysoff" -> {
                    if (!tag.type().equals("Bit")) {
                        error(errors, id, 400, "Only bit tags can have this fault.");
                        continue;
                    }
                    JsonNode on = item.get("value");
                    if (on == null || !on.isBoolean()) {
                        error(errors, id, 400, "Invalid value.");
                        continue;
                    }
                    if (operation.equals("values-alwayson")) {
                        s.shortCircuit = on.booleanValue();
                    } else {
                        s.openCircuit = on.booleanValue();
                    }
                }
                default -> throw new IllegalArgumentException("unknown operation " + operation);
            }
        }
        return errors;
    }

    private static void error(ArrayNode errors, String id, int code, String message) {
        ObjectNode node = errors.addObject();
        node.put("id", id);
        node.put("code", code);
        node.put("error", message);
    }

    private static JsonNode toJson(Object value) {
        return JSON.valueToTree(value);
    }

    private static Object fromJson(String type, JsonNode node) {
        if (node == null) {
            return null;
        }
        return switch (type) {
            case "Bit" -> node.isBoolean() ? node.booleanValue() : null;
            case "Int" -> node.canConvertToInt() && node.isIntegralNumber() ? node.intValue() : null;
            case "Float" -> node.isNumber() ? node.floatValue() : null;
            default -> null;
        };
    }

    private static Object coerce(String type, Object value) {
        return switch (type) {
            case "Bit" -> (Boolean) value;
            case "Int" -> ((Number) value).intValue();
            case "Float" -> ((Number) value).floatValue();
            default -> value; // unknown types are kept as given (for "unobserved shape" tests)
        };
    }

    static Object defaultValue(String type) {
        return switch (type) {
            case "Bit" -> Boolean.FALSE;
            case "Int" -> 0;
            default -> 0.0f;
        };
    }
}
