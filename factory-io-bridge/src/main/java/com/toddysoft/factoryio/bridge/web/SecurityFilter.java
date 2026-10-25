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

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Locale;
import java.util.Set;

/**
 * The rules every request passes (contracts/http-api.md, research R8): a loopback {@code Host} unless
 * remote access is enabled (DNS rebinding), and for changes the header {@code X-Bridge-Request: 1} and no
 * foreign {@code Origin} (other web pages). No CORS headers are ever sent.
 */
final class SecurityFilter {

    static final String REQUEST_HEADER = "X-Bridge-Request";
    private static final Set<String> CHANGING = Set.of("POST", "PUT", "PATCH", "DELETE");

    private final boolean remote;

    SecurityFilter(boolean remote) {
        this.remote = remote;
    }

    /** @throws ApiError 421 or 403 if a rule is broken */
    void check(HttpExchange exchange) {
        String host = exchange.getRequestHeaders().getFirst("Host");
        if (!remote && !isLoopbackHost(host)) {
            throw new ApiError(421, "misdirected", "this bridge only answers requests for localhost");
        }
        if (CHANGING.contains(exchange.getRequestMethod())) {
            if (!"1".equals(exchange.getRequestHeaders().getFirst(REQUEST_HEADER))) {
                throw new ApiError(403, "forbidden", "changes need the header " + REQUEST_HEADER + ": 1");
            }
            String origin = exchange.getRequestHeaders().getFirst("Origin");
            if (origin != null && !origin.equalsIgnoreCase(ownOrigin(exchange, host))) {
                throw new ApiError(403, "forbidden", "requests from other web pages are not accepted");
            }
        }
    }

    private static String ownOrigin(HttpExchange exchange, String host) {
        String scheme = exchange instanceof com.sun.net.httpserver.HttpsExchange ? "https" : "http";
        return scheme + "://" + host;
    }

    /** {@code localhost}, {@code 127.0.0.0/8} or {@code ::1}, with or without port. */
    static boolean isLoopbackHost(String host) {
        if (host == null || host.isBlank()) {
            return false;
        }
        String name = host.trim().toLowerCase(Locale.ROOT);
        if (name.startsWith("[")) {
            int end = name.indexOf(']');
            if (end < 0) {
                return false;
            }
            name = name.substring(1, end);
        } else if (name.indexOf(':') >= 0) {
            name = name.substring(0, name.lastIndexOf(':'));
        }
        if (name.equals("localhost")) {
            return true;
        }
        // Literal addresses only: never resolve a name here (that is what DNS rebinding exploits).
        if (!name.matches("[0-9.]+") && !name.matches("[0-9a-f:]+")) {
            return false;
        }
        try {
            return InetAddress.getByName(name).isLoopbackAddress();
        } catch (UnknownHostException e) {
            return false;
        }
    }
}
