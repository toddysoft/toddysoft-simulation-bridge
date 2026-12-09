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

package com.toddysoft.simulationbridge.engine;

import com.toddysoft.simulationbridge.model.MappingConfig;
import com.toddysoft.simulationbridge.model.TagRef;
import com.toddysoft.simulationbridge.state.MappingState;
import com.toddysoft.simulationbridge.state.StateStore;
import com.toddysoft.simulationbridge.transform.TransformException;
import com.toddysoft.simulationbridge.transform.Transformations;
import com.toddysoft.simulationbridge.values.Conversion;
import org.apache.plc4x.java.api.types.PlcResponseCode;
import org.apache.plc4x.java.api.types.PlcValueType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Carries source values along the mappings: for each mapping of a changed source it applies
 * the transformation and the type conversion and queues the result at the target's connection. Keeps the
 * mapping states. Thread-safe: values arrive from the workers' threads and the drivers' subscription
 * threads.
 */
final class Router {

    private static final Logger LOGGER = LoggerFactory.getLogger(Router.class);

    private final Engine engine;
    private final StateStore state;

    private volatile Map<TagRef, List<MappingConfig>> bySource = Map.of();
    private volatile Map<String, MappingConfig> byId = Map.of();
    private volatile boolean paused;

    /** Last value read per source tag. */
    private final Map<TagRef, SourceValue> lastSource = new ConcurrentHashMap<>();
    /** Per mapping: the source value last propagated and the converted value last queued. */
    private final Map<String, SourceValue> propagated = new ConcurrentHashMap<>();
    private final Map<String, Object> queued = new ConcurrentHashMap<>();
    /** Mappings whose source or connection failed; the next good value is propagated even if unchanged. */
    private final Set<String> needRefresh = ConcurrentHashMap.newKeySet();
    /** Compiled transformations per mapping. */
    private volatile Map<String, Transformations.Compiled> transformations = Map.of();
    /** Per mapping: which limit applied to the value last queued, if any. */
    private final Map<String, String> limited = new ConcurrentHashMap<>();
    /** Mappings that carry no values because a tag of theirs is gone (removed from OIP's I/O list): id → why. */
    private volatile Map<String, String> inactive = Map.of();
    /** Mappings whose scene target the watchdog holds at zero: mapping id → why. */
    private final Map<String, String> held = new ConcurrentHashMap<>();
    /** Writes collected on this thread by {@link #together}: target connection → address → pending. */
    private final ThreadLocal<Map<String, Map<String, WriteQueue.Pending>>> collecting = new ThreadLocal<>();

    Router(Engine engine, StateStore state) {
        this.engine = engine;
        this.state = state;
    }

    /**
     * Applies a new set of mappings; returns the source addresses per connection to read.
     *
     * @param nowInactive mappings that carry no values (a tag of theirs is gone), with the reason
     */
    synchronized Map<String, Set<String>> apply(List<MappingConfig> mappings, boolean nowPaused,
                                                Map<String, String> nowInactive) {
        Map<String, String> wasInactive = inactive;
        inactive = Map.copyOf(nowInactive);
        Map<String, MappingConfig> oldById = byId;
        boolean resumed = paused && !nowPaused;
        Map<TagRef, List<MappingConfig>> sources = new HashMap<>();
        Map<String, MappingConfig> ids = new HashMap<>();
        for (MappingConfig m : mappings) {
            sources.computeIfAbsent(m.source(), k -> new ArrayList<>()).add(m);
            ids.put(m.id(), m);
        }
        Map<String, Transformations.Compiled> compiled = new HashMap<>();
        for (MappingConfig m : mappings) {
            if (m.transformation() != null) {
                compiled.put(m.id(), Transformations.compile(m.transformation()));
            }
        }
        transformations = Map.copyOf(compiled);
        bySource = Map.copyOf(sources);
        byId = Map.copyOf(ids);
        paused = nowPaused;

        for (String id : oldById.keySet()) {
            if (!ids.containsKey(id)) {
                propagated.remove(id);
                queued.remove(id);
                needRefresh.remove(id);
                limited.remove(id);
                held.remove(id);
                state.removeMapping(id);
            }
        }
        Map<String, Set<String>> refresh = new HashMap<>();
        for (MappingConfig m : mappings) {
            MappingConfig old = oldById.get(m.id());
            boolean added = old == null;
            boolean enabledNow = m.isEnabled() && (old == null || !old.isEnabled());
            boolean changedTransformation = old != null && !java.util.Objects.equals(old.transformation(), m.transformation());
            if (added) {
                state.mapping(MappingState.waiting(m.id()));
            }
            String gone = nowInactive.get(m.id());
            if (gone != null) {
                state.updateMapping(m.id(), s -> s.with(MappingState.Status.WAITING, gone));
                continue;
            }
            boolean revived = wasInactive.containsKey(m.id());
            if (!m.isEnabled()) {
                state.updateMapping(m.id(), s -> s.with(MappingState.Status.DISABLED, null));
            } else if (nowPaused) {
                state.updateMapping(m.id(), s -> s.with(MappingState.Status.PAUSED, null));
            } else if (added || enabledNow || changedTransformation || resumed || revived) {
                state.updateMapping(m.id(), s -> s.status() == MappingState.Status.OK ? s
                    : s.with(MappingState.Status.WAITING, null));
                propagated.remove(m.id());
                refresh.computeIfAbsent(m.source().connectionId(), k -> new HashSet<>()).add(m.source().address());
            }
        }
        for (Map.Entry<String, Set<String>> entry : refresh.entrySet()) {
            engine.refresh(entry.getKey(), entry.getValue());
        }
        Map<String, Set<String>> result = new HashMap<>();
        for (MappingConfig m : mappings) {
            if (!nowInactive.containsKey(m.id())) {
                result.computeIfAbsent(m.source().connectionId(), k -> new HashSet<>()).add(m.source().address());
            }
        }
        return result;
    }

    /**
     * Runs {@code deliveries} (calls of {@link #source} for values read or reported together) and then queues
     * the writes they caused, per target connection at once, so that they share one write request.
     */
    void together(Runnable deliveries) {
        if (collecting.get() != null) {
            deliveries.run();
            return;
        }
        Map<String, Map<String, WriteQueue.Pending>> writes = new LinkedHashMap<>();
        collecting.set(writes);
        try {
            deliveries.run();
        } finally {
            collecting.remove();
            for (Map.Entry<String, Map<String, WriteQueue.Pending>> entry : writes.entrySet()) {
                engine.writeAll(entry.getKey(), entry.getValue());
            }
        }
    }

    /** A source value arrived; {@code force} propagates it even if unchanged (initial and refresh reads). */
    void source(String connectionId, String address, SourceValue value, boolean force) {
        TagRef ref = new TagRef(connectionId, address);
        lastSource.put(ref, value);
        for (MappingConfig m : bySource.getOrDefault(ref, List.of())) {
            state.updateMapping(m.id(), s -> s.withSource(value.object()));
            if (!m.isEnabled() || paused || held.containsKey(m.id()) || inactive.containsKey(m.id())) {
                continue;
            }
            boolean refreshNeeded = needRefresh.remove(m.id());
            if (!force && !refreshNeeded && value.sameAs(propagated.get(m.id()))) {
                continue;
            }
            if (!force) {
                engine.measurement().sourceChanged(m.id(), System.nanoTime());
            }
            propagate(m, value);
        }
    }

    private void propagate(MappingConfig m, SourceValue value) {
        PlcValueType targetType = engine.typeOf(m.target()).orElse(null);
        propagated.put(m.id(), value);
        Object input = value.plcValue();
        String limit = null;
        Transformations.Compiled transformation = transformations.get(m.id());
        if (transformation != null) {
            try {
                Transformations.Outcome outcome = transformation.apply(value.object());
                input = outcome.value();
                limit = outcome.limited();
            } catch (TransformException e) {
                fail(m.id(), "transformation failed: " + e.getMessage());
                return;
            }
        }
        Conversion.Result result = Conversion.convert(input, targetType);
        if (!result.ok()) {
            fail(m.id(), "conversion failed: " + result.message());
            return;
        }
        if (limit != null) {
            limited.put(m.id(), limit);
        } else {
            limited.remove(m.id());
        }
        queued.put(m.id(), result.value());
        Map<String, Map<String, WriteQueue.Pending>> writes = collecting.get();
        if (writes != null) {
            writes.computeIfAbsent(m.target().connectionId(), k -> new LinkedHashMap<>())
                .put(m.target().address(), new WriteQueue.Pending(result.value(), m.id()));
        } else {
            engine.write(m.target(), result.value(), m.id());
        }
    }

    /** The result of writing a mapping's value. */
    void written(String mappingId, Object value, PlcResponseCode code, String error) {
        if (!byId.containsKey(mappingId)) {
            return;
        }
        String holding = held.get(mappingId);
        if (holding != null && code == PlcResponseCode.OK) {
            state.updateMapping(mappingId, s -> s.transferred(plain(value), MappingState.Status.WATCHDOG, holding));
            return;
        }
        if (code == PlcResponseCode.OK) {
            engine.measurement().written(mappingId, System.nanoTime());
            String limit = limited.get(mappingId);
            state.updateMapping(mappingId, s -> s.transferred(plain(value),
                limit != null ? MappingState.Status.LIMITED : MappingState.Status.OK, limit));
        } else {
            needRefresh.add(mappingId);
            fail(mappingId, error != null ? "write failed: " + error
                : code == PlcResponseCode.NOT_FOUND ? "target not found" : "write refused (" + code + ")");
        }
    }

    /** A source tag could not be read. */
    void sourceFailed(String connectionId, String address, PlcResponseCode code) {
        for (MappingConfig m : bySource.getOrDefault(new TagRef(connectionId, address), List.of())) {
            needRefresh.add(m.id());
            if (m.isEnabled() && !paused) {
                fail(m.id(), code == PlcResponseCode.NOT_FOUND ? "source not found" : "source failing (" + code + ")");
            }
        }
    }

    /** A connection failed: its mappings (as source or target) fail too. */
    void connectionFailing(String connectionId, String error) {
        String name = engine.connectionName(connectionId);
        for (MappingConfig m : byId.values()) {
            if (m.source().connectionId().equals(connectionId) || m.target().connectionId().equals(connectionId)) {
                needRefresh.add(m.id());
                if (m.isEnabled() && !paused) {
                    fail(m.id(), "connection '" + name + "' failing: " + error);
                }
            }
        }
    }

    /** A connection (re)connected: re-write the last values of its targets; its sources are re-read by the worker. */
    void connected(String connectionId) {
        if (paused) {
            return;
        }
        for (MappingConfig m : byId.values()) {
            if (m.isEnabled() && m.target().connectionId().equals(connectionId) && !inactive.containsKey(m.id())) {
                SourceValue last = lastSource.get(m.source());
                if (last != null) {
                    propagate(m, last);
                }
            }
        }
    }

    /**
     * The watchdog: the PLC is stale, so the scene actuators it drives are switched off (the target type's
     * zero, without transformation), as the simulator would do with that PLC alone.
     *
     * @return how many actuators are held for the PLC
     */
    synchronized int hold(String connectionId, String cause) {
        int count = 0;
        for (MappingConfig m : byId.values()) {
            if (!m.isEnabled() || paused || !m.source().connectionId().equals(connectionId)
                || !engine.isScene(m.target().connectionId())) {
                continue;
            }
            count++;
            String why = "watchdog: '" + engine.connectionName(connectionId) + "' " + cause;
            if (held.putIfAbsent(m.id(), why) != null) {
                continue;
            }
            Object zero = zero(engine.typeOf(m.target()).orElse(null));
            state.updateMapping(m.id(), s -> s.with(MappingState.Status.WATCHDOG, why));
            LOGGER.warn("mapping {} held at zero: {}", describe(m.id()), why);
            if (zero != null) {
                engine.write(m.target(), zero, m.id());
            }
        }
        return count;
    }

    /** The PLC answers again (or the watchdog was switched off): its actuators follow it again. */
    synchronized void release(String connectionId) {
        for (MappingConfig m : byId.values()) {
            if (m.source().connectionId().equals(connectionId) && held.remove(m.id()) != null) {
                state.updateMapping(m.id(), s -> s.with(MappingState.Status.WAITING, null));
                SourceValue last = lastSource.get(m.source());
                if (last != null && m.isEnabled() && !paused) {
                    propagate(m, last);
                }
                LOGGER.info("mapping {} released by the watchdog", describe(m.id()));
            }
        }
    }

    /** The target type's zero: {@code false} for bits, 0 for numbers; {@code null} if it has none. */
    private static Object zero(PlcValueType type) {
        if (type == null) {
            return null;
        }
        Conversion.Result result = Conversion.convert(type == PlcValueType.BOOL ? Boolean.FALSE : (Object) 0L, type);
        if (!result.ok()) {
            result = Conversion.convert(0.0, type);
        }
        return result.ok() ? result.value() : null;
    }

    private void fail(String mappingId, String cause) {
        if (held.containsKey(mappingId)) {
            // held at zero by the watchdog: that is what the mapping shows until the PLC answers again
            return;
        }
        MappingState before = state.mapping(mappingId).orElse(null);
        state.updateMapping(mappingId, s -> s.with(MappingState.Status.FAILING, cause));
        if (before == null || before.status() != MappingState.Status.FAILING) {
            LOGGER.warn("mapping {} failing: {}", describe(mappingId), cause);
        }
    }

    private String describe(String mappingId) {
        MappingConfig m = byId.get(mappingId);
        return m == null ? mappingId : m.source().address() + " → " + m.target().address();
    }

    private static Object plain(Object value) {
        return value instanceof org.apache.plc4x.java.api.value.PlcValue v ? v.getObject() : value;
    }
}
