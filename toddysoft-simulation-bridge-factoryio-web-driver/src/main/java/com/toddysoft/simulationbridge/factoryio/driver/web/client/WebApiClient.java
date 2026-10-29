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

package com.toddysoft.simulationbridge.factoryio.driver.web.client;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.toddysoft.simulationbridge.factoryio.driver.web.config.FactoryIoWebConfiguration;
import com.toddysoft.simulationbridge.factoryio.driver.web.tag.Direction;
import com.toddysoft.simulationbridge.factoryio.driver.web.tag.Mode;
import com.toddysoft.simulationbridge.factoryio.driver.web.tag.TagType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509ExtendedTrustManager;
import java.io.IOException;
import java.io.InputStream;
import java.net.ConnectException;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * The HTTP side of the driver: Factory I/O's Web API over the JDK's {@link HttpClient} and Jackson.
 *
 * <p>Endpoints used: {@code GET /api/tags}, {@code GET /api/tag/values} (ids in the JSON body),
 * {@code PUT /api/tag/values} and its {@code -force}, {@code -release}, {@code -alwayson},
 * {@code -alwaysoff} variants. Every request is bounded by {@code request-timeout-ms}. HTTPS uses
 * TLS 1.3 or 1.2 with certificate and host name verification unless {@code tls.verify=false}.
 *
 * <p>Thread-safe; the connection serializes requests anyway.
 */
public final class WebApiClient implements AutoCloseable {

    private static final Logger LOGGER = LoggerFactory.getLogger(WebApiClient.class);

    /** The only TLS versions offered. */
    public static final String[] TLS_PROTOCOLS = {"TLSv1.3", "TLSv1.2"};

    private static final ObjectMapper JSON = new ObjectMapper();

    private final URI baseUri;
    private final Duration timeout;
    private final HttpClient http;

    private WebApiClient(URI baseUri, Duration timeout, HttpClient http) {
        this.baseUri = baseUri;
        this.timeout = timeout;
        this.http = http;
    }

    /**
     * Creates a client for {@code http://host:port} or {@code https://host:port}.
     *
     * @throws WebApiException with kind {@code TLS} if the trust store cannot be read
     */
    public static WebApiClient create(URI baseUri, FactoryIoWebConfiguration config) throws WebApiException {
        Duration timeout = Duration.ofMillis(Math.max(1, config.getRequestTimeoutMs()));
        SSLParameters parameters = new SSLParameters();
        parameters.setProtocols(TLS_PROTOCOLS.clone());
        HttpClient.Builder builder = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(timeout)
            .followRedirects(HttpClient.Redirect.NEVER)
            .sslParameters(parameters);
        if ("https".equals(baseUri.getScheme())) {
            builder.sslContext(sslContext(config));
        }
        return new WebApiClient(baseUri, timeout, builder.build());
    }

    private static SSLContext sslContext(FactoryIoWebConfiguration config) throws WebApiException {
        try {
            TrustManager[] trustManagers;
            if (!config.isTlsVerify()) {
                trustManagers = new TrustManager[] {new AcceptAnyTrustManager()};
            } else if (config.getTlsTrustStore() != null && !config.getTlsTrustStore().isBlank()) {
                KeyStore store = loadTrustStore(config);
                TrustManagerFactory factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
                factory.init(store);
                trustManagers = factory.getTrustManagers();
            } else {
                trustManagers = null; // the JVM's default trust store
            }
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(null, trustManagers, null);
            return context;
        } catch (GeneralSecurityException e) {
            throw new WebApiException(WebApiException.Kind.TLS, "cannot set up TLS: " + e.getMessage(), e);
        }
    }

    private static KeyStore loadTrustStore(FactoryIoWebConfiguration config) throws WebApiException {
        Path path = Path.of(config.getTlsTrustStore());
        String password = config.getTlsTrustStorePassword();
        try (InputStream in = Files.newInputStream(path)) {
            KeyStore store = KeyStore.getInstance(config.getTlsTrustStoreType());
            store.load(in, password == null ? null : password.toCharArray());
            return store;
        } catch (NoSuchFileException e) {
            throw new WebApiException(WebApiException.Kind.TLS, "trust store " + path + " not found", e);
        } catch (IOException | GeneralSecurityException e) {
            // Neither message contains the password; keep it that way (tls.trust-store-password is @Secret).
            throw new WebApiException(WebApiException.Kind.TLS, "cannot read trust store " + path + " (type "
                + config.getTlsTrustStoreType() + "): wrong password, wrong type or damaged file", e);
        }
    }

    public URI baseUri() {
        return baseUri;
    }

    /** The TLS parameters this client offers (protocols TLSv1.3 and TLSv1.2). */
    public SSLParameters sslParameters() {
        return http.sslParameters();
    }

    // ---------------------------------------------------------------------------------------------
    // Endpoints
    // ---------------------------------------------------------------------------------------------

    /** {@code GET /api/tags}: the scene's tags; an unknown {@code type} or {@code kind} is an error naming it. */
    public List<WebApiTag> tags() throws WebApiException {
        URI uri = baseUri.resolve("/api/tags");
        JsonNode root = send(HttpRequest.newBuilder(uri).GET(), uri);
        List<WebApiTag> tags = new ArrayList<>();
        for (JsonNode node : array(root, uri)) {
            tags.add(tag(node, uri));
        }
        return tags;
    }

    /**
     * {@code GET /api/tag/values} with the ids in the body.
     *
     * @return the raw JSON value per id the server reported; ids it does not know are absent
     */
    public Map<String, JsonNode> values(Collection<String> ids) throws WebApiException {
        URI uri = baseUri.resolve("/api/tag/values");
        ArrayNode body = JSON.createArrayNode();
        ids.forEach(body::add);
        JsonNode root = send(HttpRequest.newBuilder(uri).method("GET", json(body))
            .header("Content-Type", "application/json"), uri);
        Map<String, JsonNode> values = new LinkedHashMap<>();
        for (JsonNode node : array(root, uri)) {
            values.put(text(node, "id", uri), required(node, "value", uri));
        }
        return values;
    }

    /**
     * {@code PUT /api/tag/values} (or the variant for the mode) with {@code [{id, value}]}; for
     * {@code release} the body is the list of ids (observed 2026-10-25: objects are read as the empty id).
     *
     * @return the per-item errors; empty if all items were accepted
     */
    public List<WebApiError> write(Mode mode, List<WebApiValue> items) throws WebApiException {
        URI uri = baseUri.resolve("/api/tag/" + endpoint(mode));
        ArrayNode body = JSON.createArrayNode();
        for (WebApiValue item : items) {
            if (mode == Mode.RELEASE) {
                body.add(item.id());
            } else {
                ObjectNode node = body.addObject();
                node.put("id", item.id());
                node.set("value", JSON.valueToTree(item.value()));
            }
        }
        JsonNode root = send(HttpRequest.newBuilder(uri).PUT(json(body))
            .header("Content-Type", "application/json"), uri);
        List<WebApiError> errors = new ArrayList<>();
        for (JsonNode node : array(root, uri)) {
            JsonNode code = node.get("code");
            if (code == null || !code.canConvertToInt()) {
                throw badShape(uri, "error item without a numeric 'code': " + node);
            }
            errors.add(new WebApiError(text(node, "id", uri), code.intValue(), node.path("error").asText("")));
        }
        return errors;
    }

    static String endpoint(Mode mode) {
        return switch (mode) {
            case NORMAL -> "values";
            case FORCE -> "values-force";
            case RELEASE -> "values-release";
            case ALWAYS_ON -> "values-alwayson";
            case ALWAYS_OFF -> "values-alwaysoff";
        };
    }

    /**
     * Converts a JSON value to the Java value of the tag type, or {@code null} if it has another shape
     * (bit: boolean; int: integer within 32 bits; float: any number, read as float).
     */
    public static Object fromJson(TagType type, JsonNode node) {
        if (node == null) {
            return null;
        }
        return switch (type) {
            case BIT -> node.isBoolean() ? node.booleanValue() : null;
            case INT -> node.isIntegralNumber() && node.canConvertToInt() ? node.intValue() : null;
            case FLOAT -> node.isNumber() ? node.floatValue() : null;
        };
    }

    @Override
    public void close() {
        http.shutdownNow();
    }

    // ---------------------------------------------------------------------------------------------
    // HTTP and JSON plumbing
    // ---------------------------------------------------------------------------------------------

    private static HttpRequest.BodyPublisher json(JsonNode body) {
        try {
            return HttpRequest.BodyPublishers.ofByteArray(JSON.writeValueAsBytes(body));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private JsonNode send(HttpRequest.Builder builder, URI uri) throws WebApiException {
        HttpRequest request = builder.timeout(timeout).header("Accept", "application/json").build();
        long start = System.nanoTime();
        CompletableFuture<HttpResponse<byte[]>> future;
        try {
            future = http.sendAsync(request, HttpResponse.BodyHandlers.ofByteArray());
        } catch (IllegalStateException e) {
            throw new WebApiException(WebApiException.Kind.CLOSED, "request to " + uri + " failed: client closed", e);
        }
        HttpResponse<byte[]> response;
        try {
            response = future.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            throw timedOut(uri, e);
        } catch (InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw new WebApiException(WebApiException.Kind.CLOSED, "request to " + uri + " interrupted", e);
        } catch (CancellationException e) {
            throw new WebApiException(WebApiException.Kind.CLOSED, "request to " + uri + " cancelled", e);
        } catch (ExecutionException e) {
            throw translate(uri, e.getCause());
        } finally {
            if (LOGGER.isDebugEnabled()) {
                LOGGER.debug("{} {} took {} ms", request.method(), uri, (System.nanoTime() - start) / 1_000_000);
            }
        }
        if (response.statusCode() != 200) {
            throw new WebApiException(WebApiException.Kind.HTTP_STATUS,
                "HTTP " + response.statusCode() + " from " + uri);
        }
        try {
            return JSON.readTree(response.body());
        } catch (JsonProcessingException e) {
            throw new WebApiException(WebApiException.Kind.BAD_RESPONSE,
                "invalid JSON from " + uri + ": " + e.getOriginalMessage(), e);
        } catch (IOException e) {
            throw new WebApiException(WebApiException.Kind.BAD_RESPONSE,
                "invalid JSON from " + uri + ": " + e.getMessage(), e);
        }
    }

    private WebApiException timedOut(URI uri, Throwable cause) {
        return new WebApiException(WebApiException.Kind.TIMEOUT,
            "request to " + uri + " timed out after " + timeout.toMillis() + " ms (request-timeout-ms)", cause);
    }

    private WebApiException translate(URI uri, Throwable cause) {
        if (cause instanceof HttpConnectTimeoutException) {
            return new WebApiException(WebApiException.Kind.UNREACHABLE, uri.getAuthority()
                + " unreachable: no connection within " + timeout.toMillis() + " ms", cause);
        }
        if (cause instanceof HttpTimeoutException) {
            return timedOut(uri, cause);
        }
        if (cause instanceof ConnectException) {
            return new WebApiException(WebApiException.Kind.UNREACHABLE, uri.getAuthority()
                + " unreachable: connection refused (is Factory I/O's web server running? app.web_server = True)",
                cause);
        }
        if (cause instanceof SSLHandshakeException || cause instanceof SSLException) {
            return new WebApiException(WebApiException.Kind.TLS, "TLS handshake with " + uri.getAuthority()
                + " failed: " + rootMessage(cause) + " (certificate not trusted, host name mismatch or no TLS;"
                + " see tls.trust-store and tls.verify)", cause);
        }
        if (cause instanceof IOException) {
            String message = rootMessage(cause);
            if (message != null && message.toLowerCase().contains("closed")) {
                return new WebApiException(WebApiException.Kind.CLOSED, "request to " + uri + " failed: " + message, cause);
            }
            return new WebApiException(WebApiException.Kind.UNREACHABLE, "request to " + uri + " failed: " + message, cause);
        }
        return new WebApiException(WebApiException.Kind.UNREACHABLE, "request to " + uri + " failed: " + cause, cause);
    }

    private static String rootMessage(Throwable t) {
        String message = t.getMessage();
        for (Throwable c = t.getCause(); c != null && c != t; c = c.getCause()) {
            if (c.getMessage() != null) {
                message = c.getMessage();
            }
            t = c;
        }
        return message == null ? t.getClass().getSimpleName() : message;
    }

    private static Iterable<JsonNode> array(JsonNode root, URI uri) throws WebApiException {
        if (root == null || !root.isArray()) {
            throw badShape(uri, "expected a JSON array, got " + (root == null ? "nothing" : root.getNodeType()));
        }
        return root;
    }

    private static WebApiTag tag(JsonNode node, URI uri) throws WebApiException {
        String name = text(node, "name", uri);
        String id = text(node, "id", uri);
        JsonNode address = required(node, "address", uri);
        if (!address.canConvertToInt() || !address.isIntegralNumber()) {
            throw badShape(uri, "unexpected value '" + address + "' of field 'address' for tag '" + name + "'");
        }
        String typeText = text(node, "type", uri);
        TagType type = TagType.fromWebApiType(typeText).orElseThrow(() ->
            badShape(uri, "unexpected value '" + typeText + "' of field 'type' for tag '" + name
                + "' (expected Bit, Int or Float)"));
        String kindText = text(node, "kind", uri);
        Direction direction = Direction.fromWebApiKind(kindText).orElseThrow(() ->
            badShape(uri, "unexpected value '" + kindText + "' of field 'kind' for tag '" + name
                + "' (expected Input or Output)"));
        if (address.intValue() < 0 || address.intValue() >= type.addressCount()) {
            throw badShape(uri, "address " + address.intValue() + " of tag '" + name + "' is outside the "
                + type + " range 0-" + (type.addressCount() - 1));
        }
        return new WebApiTag(name, id, address.intValue(), type, direction, fromJson(type, node.get("value")),
            node.path("openCircuit").asBoolean(false), node.path("shortCircuit").asBoolean(false),
            node.path("isForced").asBoolean(false), fromJson(type, node.get("forcedValue")));
    }

    private static JsonNode required(JsonNode node, String field, URI uri) throws WebApiException {
        JsonNode value = node.get(field);
        if (value == null) {
            throw badShape(uri, "missing field '" + field + "' in " + node);
        }
        return value;
    }

    private static String text(JsonNode node, String field, URI uri) throws WebApiException {
        JsonNode value = required(node, field, uri);
        if (!value.isTextual()) {
            throw badShape(uri, "field '" + field + "' is not a string in " + node);
        }
        return value.textValue();
    }

    private static WebApiException badShape(URI uri, String detail) {
        return new WebApiException(WebApiException.Kind.BAD_RESPONSE, "unexpected answer from " + uri + ": " + detail);
    }

    /**
     * Accepts any server certificate and skips host name verification ({@code tls.verify=false}).
     * Host name verification is done by the extended trust manager methods, so implementing them as
     * no-ops is what disables it for this client only, not JVM-wide.
     */
    private static final class AcceptAnyTrustManager extends X509ExtendedTrustManager {
        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType, Socket socket) {
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType, Socket socket) {
        }

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType, SSLEngine engine) {
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType, SSLEngine engine) {
        }

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType) {
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType) {
        }

        @Override
        public X509Certificate[] getAcceptedIssuers() {
            return new X509Certificate[0];
        }
    }
}
