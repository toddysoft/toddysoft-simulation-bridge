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

package com.toddysoft.simulationbridge.model;

import com.toddysoft.simulationbridge.scene.Simulator;
import com.toddysoft.simulationbridge.scene.oip.OipAddress;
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
 * The configuration rules that need only the configuration itself. Rules that need the connected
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
        if (config.simulator() == null) {
            throw ValidationException.invalid("the simulator is missing (factory-io or oip)");
        }
        checkWatchdog(config);
        if (config.ioList() != null && config.simulator() != SimulatorType.OIP) {
            throw ValidationException.invalid("only an Open Industry Project configuration has an I/O list");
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
                if (config.simulator() == SimulatorType.OIP) {
                    checkOipScene(c);
                }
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
                throw ValidationException.invalid(Simulator.of(config.simulator()).tagsHint()
                    + " and cannot be added by address");
            }
            if (!added.add(tag.ref())) {
                throw ValidationException.conflict("tag " + tag.address() + " is added twice to '" + c.name() + "'");
            }
        }

        Map<String, SceneTag> imported = config.simulator() == SimulatorType.OIP ? checkIoList(config.ioList()) : null;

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
            if (imported != null) {
                checkSceneEnd(config, imported, m.source(), true);
                checkSceneEnd(config, imported, m.target(), false);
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

    private static void checkWatchdog(Config config) {
        Watchdog w = config.watchdog();
        if (w != null && (w.timeoutMs() < Watchdog.MIN_TIMEOUT_MS || w.timeoutMs() > Watchdog.MAX_TIMEOUT_MS)) {
            throw ValidationException.invalid("the watchdog timeout must be " + Watchdog.MIN_TIMEOUT_MS + "-"
                + Watchdog.MAX_TIMEOUT_MS + " ms, not " + w.timeoutMs());
        }
    }

    /** OIP is reached over Modbus TCP and polled fast, but not without pause. */
    private static void checkOipScene(ConnectionConfig c) {
        if (!c.connectionString().strip().toLowerCase(Locale.ROOT).startsWith("modbus-tcp:")) {
            throw ValidationException.invalid("the Open Industry Project scene '" + c.name() + "' is reached over Modbus "
                + "TCP: its connection string must start with modbus-tcp://");
        }
        if (c.pollIntervalMs() < SimulatorType.OIP_MIN_POLL_MS || c.pollIntervalMs() > SimulatorType.OIP_MAX_POLL_MS) {
            throw ValidationException.invalid("poll interval of '" + c.name() + "' must be " + SimulatorType.OIP_MIN_POLL_MS
                + "-" + SimulatorType.OIP_MAX_POLL_MS + " ms for an Open Industry Project scene, not " + c.pollIntervalMs());
        }
    }

    /** The imported tags by address; each one valid, each address once. */
    private static Map<String, SceneTag> checkIoList(IoList list) {
        Map<String, SceneTag> byAddress = new HashMap<>();
        if (list == null) {
            return byAddress;
        }
        for (SceneTag t : list.tags()) {
            String where = "I/O list line " + t.line() + " (" + t.address() + ")";
            if (t.isRemoved() && t.address().startsWith(SceneTag.REMOVED_PREFIX)) {
                // a removed tag whose address a newer list gave to another tag: kept for its mappings only
                if (byAddress.putIfAbsent(t.address(), t) != null) {
                    throw ValidationException.invalid("address " + t.address() + " is listed twice in the I/O list");
                }
                continue;
            }
            OipAddress address;
            try {
                address = OipAddress.parse(t.address());
            } catch (IllegalArgumentException e) {
                throw ValidationException.invalid(where + ": " + e.getMessage());
            }
            if (!address.text().equals(t.address())) {
                throw ValidationException.invalid(where + ": the address is not normalised (" + address.text() + ")");
            }
            if (!address.fits(t.type())) {
                throw ValidationException.invalid(where + ": type " + t.type() + " does not fit the address");
            }
            if (!(address.sensor() ? SceneTag.SENSOR : SceneTag.ACTUATOR).equals(t.direction())) {
                throw ValidationException.invalid(where + ": direction " + t.direction() + " does not match the address");
            }
            if (t.marker() != null && !SceneTag.MARKERS.contains(t.marker())) {
                throw ValidationException.invalid(where + ": unknown marker '" + t.marker() + "'");
            }
            if (byAddress.putIfAbsent(t.address(), t) != null) {
                throw ValidationException.invalid("address " + t.address() + " is listed twice in the I/O list");
            }
        }
        return byAddress;
    }

    /** A mapping end on the OIP scene: an imported tag, a sensor as source, an actuator as target. */
    private static void checkSceneEnd(Config config, Map<String, SceneTag> imported, TagRef end, boolean source) {
        boolean scene = config.connection(end.connectionId()).map(c -> c.role() == Role.SCENE).orElse(false);
        if (!scene) {
            return;
        }
        SceneTag t = imported.get(end.address());
        if (t == null) {
            throw ValidationException.invalid("there is no tag " + end.address() + " in the I/O list");
        }
        String named = t.address() + (t.name() == null ? "" : " (" + t.name() + ")");
        if (source && !t.isSensor()) {
            throw ValidationException.invalid(named + " is an actuator of the scene and can only be a target");
        }
        if (!source && t.isSensor()) {
            throw ValidationException.invalid(named + " is a sensor of the scene and can only be a source");
        }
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
