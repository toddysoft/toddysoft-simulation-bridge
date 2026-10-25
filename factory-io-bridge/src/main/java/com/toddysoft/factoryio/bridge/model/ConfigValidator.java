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

package com.toddysoft.factoryio.bridge.model;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The rules of data-model.md that need only the configuration itself. Rules that need the connected
 * drivers (readable, writable, value types) are checked by the engine.
 */
public final class ConfigValidator {

    public static final int MAX_NAME_LENGTH = 64;

    private ConfigValidator() {
    }

    /** @throws ValidationException naming the first broken rule */
    public static void validate(Config config) {
        if (config.version() != Config.VERSION) {
            throw ValidationException.invalid("configuration version " + config.version() + " is not supported (expected "
                + Config.VERSION + ")");
        }
        Set<String> ids = new HashSet<>();
        Set<String> names = new HashSet<>();
        int scenes = 0;
        for (ConnectionConfig c : config.connections()) {
            if (!ids.add(c.id())) {
                throw ValidationException.invalid("connection id " + c.id() + " is used twice");
            }
            if (c.name() == null || c.name().isBlank()) {
                throw ValidationException.invalid("a connection needs a name");
            }
            if (c.name().length() > MAX_NAME_LENGTH) {
                throw ValidationException.invalid("connection name '" + c.name().substring(0, 20) + "…' is longer than "
                    + MAX_NAME_LENGTH + " characters");
            }
            if (!names.add(c.name())) {
                throw ValidationException.conflict("connection name '" + c.name() + "' is not unique");
            }
            if (c.connectionString() == null || c.connectionString().isBlank()) {
                throw ValidationException.invalid("connection '" + c.name() + "' needs a connection string");
            }
            checkConnectionString(c);
            if (c.pollIntervalMs() < 1 || c.pollIntervalMs() > 60_000) {
                throw ValidationException.invalid("poll interval of '" + c.name() + "' must be 1-60000 ms, not "
                    + c.pollIntervalMs());
            }
            if (c.role() == Role.SCENE) {
                scenes++;
            } else if (c.runStateTag() != null) {
                throw ValidationException.invalid("only the scene connection has a run state tag ('" + c.name() + "')");
            }
        }
        if (scenes > 1) {
            throw ValidationException.conflict("there can be only one scene connection");
        }

        Set<TagRef> added = new HashSet<>();
        for (AddedTag tag : config.tags()) {
            ConnectionConfig c = config.connection(tag.connectionId()).orElseThrow(() ->
                ValidationException.invalid("tag " + tag.address() + " refers to an unknown connection"));
            if (c.role() == Role.SCENE) {
                throw ValidationException.invalid("tags of the scene come from browsing and cannot be added by address");
            }
            if (!added.add(tag.ref())) {
                throw ValidationException.conflict("tag " + tag.address() + " is added twice to '" + c.name() + "'");
            }
        }

        Map<TagRef, MappingConfig> byTarget = new HashMap<>();
        Set<String> mappingIds = new HashSet<>();
        for (MappingConfig m : config.mappings()) {
            if (!mappingIds.add(m.id())) {
                throw ValidationException.invalid("mapping id " + m.id() + " is used twice");
            }
            if (config.connection(m.source().connectionId()).isEmpty()
                || config.connection(m.target().connectionId()).isEmpty()) {
                throw ValidationException.invalid("mapping " + m.id() + " refers to an unknown connection");
            }
            if (m.source().connectionId().equals(m.target().connectionId())) {
                throw ValidationException.invalid("a mapping needs two different connections (the PLC can copy its own "
                    + "values itself)");
            }
            MappingConfig other = byTarget.putIfAbsent(m.target(), m);
            if (other != null) {
                throw ValidationException.conflict("target " + m.target().address() + " already has a source ("
                    + other.source().address() + ")");
            }
            if (m.transformation() != null) {
                TransformationRules.validateStructure(m.transformation());
            }
        }
        checkLoops(config.mappings());
    }

    /**
     * PLC4X's driver manager reads a connection string as a {@code java.net.URI} and takes the protocol from
     * its scheme; a string it cannot read would only fail later, at every connection attempt. The message
     * leaves the string out (it may hold a password).
     */
    private static void checkConnectionString(ConnectionConfig c) {
        String reason = null;
        try {
            URI uri = new URI(c.connectionString().strip());
            if (uri.getScheme() == null) {
                reason = "it does not start with a protocol";
            }
        } catch (URISyntaxException e) {
            reason = e.getReason().equals("Expected authority")
                ? "nothing follows '//' (give the host or address after it)"
                : e.getReason().toLowerCase(Locale.ROOT) + (e.getIndex() >= 0 ? " at position " + (e.getIndex() + 1) : "");
        }
        if (reason != null) {
            throw ValidationException.invalid("the connection string of '" + c.name() + "' is not valid: " + reason
                + " (it looks like protocol://host or protocol:transport://host, e.g. s7://192.168.0.10)");
        }
    }

    /** A mapping must not close a loop: following targets as sources must never come back. */
    private static void checkLoops(List<MappingConfig> mappings) {
        Map<TagRef, List<TagRef>> edges = new HashMap<>();
        for (MappingConfig m : mappings) {
            edges.computeIfAbsent(m.source(), k -> new java.util.ArrayList<>()).add(m.target());
        }
        Set<TagRef> done = new HashSet<>();
        for (TagRef start : edges.keySet()) {
            Deque<TagRef> path = new ArrayDeque<>();
            Set<TagRef> onPath = new HashSet<>();
            if (cycle(start, edges, done, path, onPath)) {
                throw ValidationException.conflict("the mapping would create a loop: " + String.join(" → ",
                    path.stream().map(TagRef::address).toList().reversed()));
            }
        }
    }

    private static boolean cycle(TagRef node, Map<TagRef, List<TagRef>> edges, Set<TagRef> done, Deque<TagRef> path,
                                 Set<TagRef> onPath) {
        if (onPath.contains(node)) {
            path.push(node);
            return true;
        }
        if (done.contains(node)) {
            return false;
        }
        path.push(node);
        onPath.add(node);
        for (TagRef next : edges.getOrDefault(node, List.of())) {
            if (cycle(next, edges, done, path, onPath)) {
                return true;
            }
        }
        onPath.remove(node);
        path.pop();
        done.add(node);
        return false;
    }
}
