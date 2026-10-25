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
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsParameters;
import com.sun.net.httpserver.HttpsServer;
import com.toddysoft.factoryio.bridge.config.Json;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The bridge's HTTP server: the UI's static files and the JSON API (contracts/http-api.md), on the JDK's
 * {@code HttpServer} (HTTPS when a TLS context is given). Requests run on virtual threads; every request
 * passes the {@link SecurityFilter} and, if an authenticator is set, the authentication check.
 */
public final class Server implements AutoCloseable {

    private static final Logger LOGGER = LoggerFactory.getLogger(Server.class);

    /** An API endpoint. */
    @FunctionalInterface
    public interface Handler {
        Response handle(Request request) throws Exception;
    }

    /** An endpoint that writes the response itself (the event stream). */
    @FunctionalInterface
    public interface RawHandler {
        void handle(HttpExchange exchange) throws Exception;
    }

    /** Decides whether a request may pass; answers 401 by throwing {@link ApiError}. */
    @FunctionalInterface
    public interface Authenticator {
        void check(HttpExchange exchange, String path);
    }

    private record Route(String method, Pattern pattern, List<String> variables, Handler handler, RawHandler raw) {
    }

    private final HttpServer server;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final SecurityFilter security;
    private final List<Route> routes = new ArrayList<>();
    private volatile Authenticator authenticator;
    private final boolean https;

    /**
     * @param bind   address to listen on
     * @param port   port, {@code 0} for an ephemeral one
     * @param remote whether remote access is enabled (relaxes the Host check; authentication is required)
     * @param tls    TLS context for HTTPS, or {@code null} for HTTP
     */
    public Server(String bind, int port, boolean remote, SSLContext tls) throws IOException {
        InetSocketAddress address = new InetSocketAddress(InetAddress.getByName(bind), port);
        if (tls != null) {
            HttpsServer httpsServer = HttpsServer.create(address, 0);
            httpsServer.setHttpsConfigurator(new HttpsConfigurator(tls) {
                @Override
                public void configure(HttpsParameters params) {
                    SSLParameters parameters = tls.getDefaultSSLParameters();
                    parameters.setProtocols(new String[] {"TLSv1.3", "TLSv1.2"});
                    params.setSSLParameters(parameters);
                }
            });
            server = httpsServer;
        } else {
            server = HttpServer.create(address, 0);
        }
        this.https = tls != null;
        this.security = new SecurityFilter(remote);
        server.setExecutor(executor);
        server.createContext("/", this::dispatch);
    }

    public void authenticator(Authenticator value) {
        this.authenticator = value;
    }

    /** Registers an endpoint; path variables are written {@code {name}} and match one segment. */
    public void route(String method, String path, Handler handler) {
        add(method, path, handler, null);
    }

    public void raw(String method, String path, RawHandler handler) {
        add(method, path, null, handler);
    }

    private void add(String method, String path, Handler handler, RawHandler raw) {
        List<String> variables = new ArrayList<>();
        Matcher m = Pattern.compile("\\{([a-zA-Z]+)}").matcher(path);
        StringBuilder regex = new StringBuilder();
        int last = 0;
        while (m.find()) {
            regex.append(Pattern.quote(path.substring(last, m.start()))).append("([^/]+)");
            variables.add(m.group(1));
            last = m.end();
        }
        regex.append(Pattern.quote(path.substring(last)));
        routes.add(new Route(method, Pattern.compile(regex.toString()), variables, handler, raw));
    }

    public void start() {
        server.start();
        LOGGER.info("web UI: {}", uri());
    }

    public InetSocketAddress address() {
        return server.getAddress();
    }

    /** The URI of the UI, e.g. {@code http://127.0.0.1:8085/}. */
    public URI uri() {
        InetSocketAddress a = address();
        String host = a.getAddress().getHostAddress();
        if (host.contains(":")) {
            host = "[" + host + "]";
        }
        return URI.create((https ? "https" : "http") + "://" + host + ":" + a.getPort() + "/");
    }

    @Override
    public void close() {
        server.stop(0);
        executor.shutdownNow();
    }

    // ---------------------------------------------------------------------------------------------

    private void dispatch(HttpExchange exchange) throws IOException {
        try (exchange) {
            String path = exchange.getRequestURI().getRawPath();
            try {
                security.check(exchange);
                Authenticator auth = authenticator;
                if (auth != null) {
                    auth.check(exchange, path);
                }
                if (exchange.getRequestMethod().equals("GET") && !path.startsWith("/api/")) {
                    serveStatic(exchange, path);
                    return;
                }
                if (exchange.getRequestMethod().equals("OPTIONS")) {
                    throw new ApiError(405, "method-not-allowed", "OPTIONS is not supported");
                }
                for (Route route : routes) {
                    Matcher m = route.pattern().matcher(path);
                    if (!m.matches()) {
                        continue;
                    }
                    if (!route.method().equals(exchange.getRequestMethod())) {
                        continue;
                    }
                    Map<String, String> variables = new LinkedHashMap<>();
                    for (int i = 0; i < route.variables().size(); i++) {
                        variables.put(route.variables().get(i), URLDecoder.decode(m.group(i + 1), StandardCharsets.UTF_8));
                    }
                    if (route.raw() != null) {
                        route.raw().handle(exchange);
                        return;
                    }
                    write(exchange, route.handler().handle(new Request(exchange, variables)));
                    return;
                }
                throw ApiError.notFound("no such endpoint: " + exchange.getRequestMethod() + " " + path);
            } catch (ApiError e) {
                writeJson(exchange, e.status(), e.body());
            } catch (com.toddysoft.factoryio.bridge.model.ValidationException e) {
                int status = e.kind() == com.toddysoft.factoryio.bridge.model.ValidationException.Kind.CONFLICT ? 409 : 400;
                writeJson(exchange, status, Map.of("error", status == 409 ? "conflict" : "invalid", "message", e.getMessage()));
            } catch (com.toddysoft.factoryio.bridge.config.ConfigException e) {
                LOGGER.error("configuration could not be stored: {}", e.getMessage());
                writeJson(exchange, 500, Map.of("error", "config", "message", e.getMessage()));
            } catch (Exception e) {
                LOGGER.error("request {} {} failed", exchange.getRequestMethod(), path, e);
                writeJson(exchange, 500, Map.of("error", "internal", "message", "internal error: " + e));
            }
        }
    }

    private void serveStatic(HttpExchange exchange, String path) throws IOException {
        Optional<StaticFiles.File> file = StaticFiles.find(path);
        if (file.isEmpty()) {
            throw ApiError.notFound("no such file: " + path);
        }
        exchange.getResponseHeaders().set("Content-Type", file.get().contentType());
        exchange.getResponseHeaders().set("Content-Security-Policy", "default-src 'self'");
        exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        exchange.getResponseHeaders().set("Cache-Control", "no-cache");
        exchange.sendResponseHeaders(200, file.get().content().length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(file.get().content());
        }
    }

    private static void write(HttpExchange exchange, Response response) throws IOException {
        if (response.raw() != null) {
            exchange.getResponseHeaders().set("Content-Type", response.contentType());
            if (response.fileName() != null) {
                exchange.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"" + response.fileName() + "\"");
            }
            exchange.getResponseHeaders().set("Cache-Control", "no-store");
            exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
            exchange.sendResponseHeaders(response.status(), response.raw().length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(response.raw());
            }
            return;
        }
        if (response.body() == null) {
            exchange.getResponseHeaders().set("Cache-Control", "no-store");
            exchange.sendResponseHeaders(response.status(), -1);
            return;
        }
        writeJson(exchange, response.status(), response.body());
    }

    static void writeJson(HttpExchange exchange, int status, Object body) throws IOException {
        byte[] bytes = Json.MAPPER.writeValueAsBytes(body);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
