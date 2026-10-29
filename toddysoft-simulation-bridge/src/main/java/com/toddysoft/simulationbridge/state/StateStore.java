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

package com.toddysoft.simulationbridge.state;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

/**
 * The bridge's runtime state as immutable values, shared by the engine (which writes it) and the HTTP
 * layer (which reads snapshots and listens for changes). Thread-safe; listeners are called on the thread
 * making the change and must not block; a throwing listener does not affect others.
 */
public final class StateStore {

    private static final Logger LOGGER = LoggerFactory.getLogger(StateStore.class);

    /** Everything at one moment. */
    public record Snapshot(BridgeState bridge, List<ConnectionState> connections, Map<String, List<TagInfo>> tags,
                           List<MappingState> mappings) {
    }

    private volatile BridgeState bridge = new BridgeState(false, null, null);
    private final Map<String, ConnectionState> connections = new ConcurrentHashMap<>();
    private final Map<String, List<TagInfo>> tags = new ConcurrentHashMap<>();
    private final Map<String, MappingState> mappings = new ConcurrentHashMap<>();
    /** Current values of tags that are read for display (the scene's tags): connection → address → value. */
    private final Map<String, Map<String, Object>> tagValues = new ConcurrentHashMap<>();
    private final List<Consumer<StateEvent>> listeners = new CopyOnWriteArrayList<>();

    public Snapshot snapshot() {
        return new Snapshot(bridge, List.copyOf(connections.values()), Map.copyOf(tags), List.copyOf(mappings.values()));
    }

    public BridgeState bridge() {
        return bridge;
    }

    public Optional<ConnectionState> connection(String id) {
        return Optional.ofNullable(connections.get(id));
    }

    public List<TagInfo> tags(String connectionId) {
        return tags.getOrDefault(connectionId, List.of());
    }

    /** The values read for display of a connection's tags (address → value); empty if none are read. */
    public Map<String, Object> tagValues(String connectionId) {
        Map<String, Object> values = tagValues.get(connectionId);
        return values == null ? Map.of() : Map.copyOf(values);
    }

    /** All values read for display, by connection. */
    public Map<String, Map<String, Object>> tagValues() {
        Map<String, Map<String, Object>> all = new java.util.LinkedHashMap<>();
        tagValues.forEach((id, values) -> all.put(id, Map.copyOf(values)));
        return all;
    }

    /**
     * Sets the value read for display of a tag ({@code null}: not readable now); fires a {@code tagValue}
     * event only if it changed.
     */
    public void tagValue(String connectionId, String address, Object value) {
        Map<String, Object> values = tagValues.computeIfAbsent(connectionId, k -> new ConcurrentHashMap<>());
        Object before = value == null ? values.remove(address) : values.put(address, value);
        if (java.util.Objects.equals(before, value)) {
            return;
        }
        Map<String, Object> payload = new java.util.LinkedHashMap<>();
        payload.put("connectionId", connectionId);
        payload.put("address", address);
        payload.put("value", value);
        fire(new StateEvent("tagValue", connectionId + "|" + address, payload));
    }

    /** Forgets the display values of a connection's tags that are no longer read. */
    public void retainTagValues(String connectionId, java.util.Set<String> addresses) {
        Map<String, Object> values = tagValues.get(connectionId);
        if (values != null) {
            for (String address : List.copyOf(values.keySet())) {
                if (!addresses.contains(address)) {
                    tagValue(connectionId, address, null);
                }
            }
        }
    }

    public Optional<MappingState> mapping(String id) {
        return Optional.ofNullable(mappings.get(id));
    }

    public void bridge(BridgeState state) {
        updateBridge(old -> state);
    }

    /** Atomically updates the bridge state; fires an event only if it changed. */
    public void updateBridge(UnaryOperator<BridgeState> update) {
        BridgeState before;
        BridgeState after;
        synchronized (this) {
            before = bridge;
            after = update.apply(before);
            bridge = after;
        }
        if (!after.equals(before)) {
            fire(new StateEvent("bridge", null, after));
        }
    }

    public void connection(ConnectionState state) {
        connections.put(state.connectionId(), state);
        fire(new StateEvent("connection", state.connectionId(), state));
    }

    /** Sets the tag list of a connection; fires an event only if it changed. */
    public void tags(String connectionId, List<TagInfo> list) {
        List<TagInfo> copy = List.copyOf(list);
        if (copy.equals(tags.put(connectionId, copy))) {
            return;
        }
        fire(new StateEvent("tags", connectionId, Map.of("connectionId", connectionId, "tags", tags.get(connectionId))));
    }

    public void removeConnection(String id) {
        connections.remove(id);
        tags.remove(id);
        tagValues.remove(id);
        fire(new StateEvent("connection", id, null));
    }

    public void mapping(MappingState state) {
        mappings.put(state.mappingId(), state);
        fire(new StateEvent("mapping", state.mappingId(), state));
    }

    /** Atomically updates a mapping's state; ignored if the mapping is unknown (removed meanwhile). */
    public void updateMapping(String id, UnaryOperator<MappingState> update) {
        MappingState result = mappings.computeIfPresent(id, (k, old) -> update.apply(old));
        if (result != null) {
            fire(new StateEvent("mapping", id, result));
        }
    }

    public void removeMapping(String id) {
        mappings.remove(id);
        fire(new StateEvent("mapping", id, null));
    }

    /** Announces a configuration change (the UI reloads its view of the configuration). */
    public void configChanged() {
        fire(new StateEvent("config", null, null));
    }

    /** Sends a state that is not kept here (statistics, measurements) to the listeners. */
    public void publish(String type, String id, Object payload) {
        fire(new StateEvent(type, id, payload));
    }

    public void addListener(Consumer<StateEvent> listener) {
        listeners.add(listener);
    }

    public void removeListener(Consumer<StateEvent> listener) {
        listeners.remove(listener);
    }

    public int listenerCount() {
        return listeners.size();
    }

    private void fire(StateEvent event) {
        for (Consumer<StateEvent> listener : new ArrayList<>(listeners)) {
            try {
                listener.accept(event);
            } catch (RuntimeException e) {
                LOGGER.warn("state listener failed: {}", e.toString());
            }
        }
    }
}
