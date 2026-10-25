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

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpExchange;
import com.toddysoft.factoryio.bridge.config.Json;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/** One API request: method, path variables, query parameters and the body. */
public final class Request {

    private final HttpExchange exchange;
    private final Map<String, String> pathVariables;
    private final Map<String, String> query;
    private byte[] body;

    Request(HttpExchange exchange, Map<String, String> pathVariables) {
        this.exchange = exchange;
        this.pathVariables = pathVariables;
        this.query = parseQuery(exchange.getRequestURI().getRawQuery());
    }

    private static Map<String, String> parseQuery(String raw) {
        Map<String, String> map = new LinkedHashMap<>();
        if (raw != null) {
            for (String pair : raw.split("&")) {
                if (pair.isEmpty()) {
                    continue;
                }
                String[] kv = pair.split("=", 2);
                map.put(URLDecoder.decode(kv[0], StandardCharsets.UTF_8),
                    kv.length > 1 ? URLDecoder.decode(kv[1], StandardCharsets.UTF_8) : "");
            }
        }
        return map;
    }

    public HttpExchange exchange() {
        return exchange;
    }

    public String method() {
        return exchange.getRequestMethod();
    }

    /** A path variable such as {@code {id}}, URL-decoded. */
    public String path(String name) {
        return pathVariables.get(name);
    }

    public String query(String name) {
        return query.get(name);
    }

    public String query(String name, String fallback) {
        return query.getOrDefault(name, fallback);
    }

    public byte[] body() throws IOException {
        if (body == null) {
            body = exchange.getRequestBody().readNBytes(16 * 1024 * 1024);
        }
        return body;
    }

    /** The body as an object of the given type; malformed JSON is a 400. */
    public <T> T json(Class<T> type) throws IOException {
        try {
            T value = Json.MAPPER.readValue(body(), type);
            if (value == null) {
                throw ApiError.badRequest("the request needs a JSON body");
            }
            return value;
        } catch (JsonProcessingException e) {
            throw ApiError.badRequest("invalid JSON: " + e.getOriginalMessage());
        }
    }

    public JsonNode jsonTree() throws IOException {
        try {
            JsonNode node = Json.MAPPER.readTree(body());
            if (node == null || node.isMissingNode()) {
                throw ApiError.badRequest("the request needs a JSON body");
            }
            return node;
        } catch (JsonProcessingException e) {
            throw ApiError.badRequest("invalid JSON: " + e.getOriginalMessage());
        }
    }
}
