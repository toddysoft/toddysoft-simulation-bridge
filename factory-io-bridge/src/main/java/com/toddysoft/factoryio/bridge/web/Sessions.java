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

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Login sessions: random 256-bit tokens that expire after a period without requests. Kept in memory
 * only, so a restart logs everybody out. Thread-safe.
 */
final class Sessions {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final Duration timeout;
    private final Clock clock;
    private final Map<String, Instant> lastUse = new ConcurrentHashMap<>();

    Sessions(Duration timeout, Clock clock) {
        this.timeout = timeout;
        this.clock = clock;
    }

    String create() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        lastUse.put(token, clock.instant());
        return token;
    }

    /** Whether the token belongs to a live session; a valid use extends it. */
    boolean valid(String token) {
        if (token == null) {
            return false;
        }
        Instant now = clock.instant();
        Instant last = lastUse.get(token);
        if (last == null) {
            return false;
        }
        if (now.isAfter(last.plus(timeout))) {
            lastUse.remove(token);
            return false;
        }
        lastUse.put(token, now);
        return true;
    }

    void remove(String token) {
        if (token != null) {
            lastUse.remove(token);
        }
    }

    void clear() {
        lastUse.clear();
    }
}
