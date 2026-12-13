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

import com.toddysoft.simulationbridge.model.AddedTag;
import com.toddysoft.simulationbridge.model.Config;
import com.toddysoft.simulationbridge.model.ConnectionConfig;
import com.toddysoft.simulationbridge.model.MappingConfig;
import com.toddysoft.simulationbridge.model.Role;
import com.toddysoft.simulationbridge.model.SceneTag;
import com.toddysoft.simulationbridge.model.TagRef;
import com.toddysoft.simulationbridge.model.ValidationException;
import com.toddysoft.simulationbridge.model.Watchdog;
import com.toddysoft.simulationbridge.scene.Simulator;
import com.toddysoft.simulationbridge.state.ConnectionState;
import com.toddysoft.simulationbridge.state.StateStore;
import com.toddysoft.simulationbridge.state.TagInfo;
import com.toddysoft.simulationbridge.transform.Transformations;
import com.toddysoft.simulationbridge.values.Conversion;
import com.toddysoft.simulationbridge.values.TypeClass;
import org.apache.plc4x.java.api.types.PlcValueType;

import java.time.Duration;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Runs a configuration: one {@link ConnectionWorker} per connection and the {@link Router} for the
 * mappings. {@link #apply(Config)} changes the running configuration without disturbing connections and
 * mappings that did not change. Thread-safe.
 */
public final class Engine implements AutoCloseable {

    private final Drivers drivers;
    private final StateStore state;
    private final Router router;
    private final Map<String, ConnectionWorker> workers = new ConcurrentHashMap<>();
    private volatile Config config = Config.empty();
    private volatile Backoff backoff = Backoff.DEFAULT;
    private volatile Duration unanswered = ConnectionWorker.UNANSWERED;
    private final Measurement measurement = new Measurement();
    private final SceneStats sceneStats = new SceneStats();
    private final PlcHealth health = new PlcHealth();
    private long ticks;
    /**
     * Every 100 ms: the PLCs' health and the watchdog; once a second: the scene's statistics and a running
     * measurement's results for the UI.
     */
    private final ScheduledExecutorService ticker = Executors.newSingleThreadScheduledExecutor(r ->
        Thread.ofPlatform().daemon().name("bridge-ticker").unstarted(r));

    public Engine(Drivers drivers, StateStore state) {
        this.drivers = drivers;
        this.state = state;
        this.router = new Router(this, state);
        ticker.scheduleAtFixedRate(this::tick, 100, 100, TimeUnit.MILLISECONDS);
    }

    /** The latency measurement (off unless started). */
    public Measurement measurement() {
        return measurement;
    }

    /** How the scene is actually polled, or empty without a scene connection. */
    public Optional<SceneStats.Summary> sceneStats() {
        return config.scene().map(c -> sceneStats.summary(c.pollIntervalMs()));
    }

    /** Whether the PLCs answer. */
    public PlcHealth health() {
        return health;
    }

    boolean isScene(String connectionId) {
        return config.connection(connectionId).map(c -> c.role() == Role.SCENE).orElse(false);
    }

    private void tick() {
        try {
            checkHealth();
            if (++ticks % 10 == 0) {
                sceneStats().ifPresent(s -> state.publish("scene", null, s));
                if (measurement.running()) {
                    state.publish("measurement", null, measurement.summary());
                }
            }
        } catch (RuntimeException e) {
            // never let the ticker die
            org.slf4j.LoggerFactory.getLogger(Engine.class).warn("statistics failed: {}", e.toString());
        }
    }

    public Config config() {
        return config;
    }

    public Drivers drivers() {
        return drivers;
    }

    /** Reconnect delays (tests shorten them). */
    public void backoff(Backoff value) {
        this.backoff = value;
    }

    /** How long a connection may answer every read and write with an error before it is reopened (tests shorten it). */
    public void unanswered(Duration value) {
        this.unanswered = value;
        workers.values().forEach(w -> w.unanswered(value));
    }

    /** Runs the given configuration (already validated and stored). */
    public synchronized void apply(Config next) {
        Config previous = config;
        for (ConnectionConfig old : previous.connections()) {
            if (next.connection(old.id()).isEmpty()) {
                stop(old.id());
                state.removeConnection(old.id());
            }
        }
        boolean simulatorChanged = previous.simulator() != next.simulator();
        for (ConnectionConfig c : next.connections()) {
            Optional<ConnectionConfig> old = previous.connection(c.id());
            List<String> added = addedTags(next, c.id());
            boolean scene = c.role() == Role.SCENE;
            ConnectionWorker worker = workers.get(c.id());
            if (old.isEmpty() || worker == null || restartNeeded(old.get(), c) || (scene && simulatorChanged)) {
                stop(c.id());
                if (scene) {
                    sceneStats.reset();
                }
                worker = new ConnectionWorker(c, added, scene ? SceneView.of(next) : SceneView.DRIVER,
                    scene ? sceneStats : null, drivers, state, router, backoff, unanswered);
                workers.put(c.id(), worker);
                worker.start();
            } else {
                if (!added.equals(addedTags(previous, c.id()))) {
                    worker.addedTags(added);
                }
                if (scene && !Objects.equals(sceneTags(previous), sceneTags(next))) {
                    worker.view(SceneView.of(next));
                }
            }
        }
        config = next;
        Watchdog watchdog = next.watchdogOrDefault();
        Duration ping = watchdog.enabled() ? Duration.ofMillis(Math.max(100, watchdog.timeoutMs() / 2))
            : Duration.ofSeconds(2);
        for (ConnectionConfig c : next.connections()) {
            ConnectionWorker worker = workers.get(c.id());
            if (worker != null && c.role() == Role.PLC) {
                worker.idlePing(ping);
            }
        }
        Map<String, Set<String>> sources = router.apply(next.mappings(), next.paused(), inactive(next));
        for (Map.Entry<String, ConnectionWorker> entry : workers.entrySet()) {
            entry.getValue().sources(sources.getOrDefault(entry.getKey(), Set.of()));
        }
        state.updateBridge(b -> b.withPaused(next.paused()));
    }

    private static boolean restartNeeded(ConnectionConfig a, ConnectionConfig b) {
        return !a.connectionString().equals(b.connectionString()) || !Objects.equals(a.pollIntervalMs(), b.pollIntervalMs())
            || a.role() != b.role() || !Objects.equals(a.browse(), b.browse())
            || !Objects.equals(a.browseQuery(), b.browseQuery()) || !Objects.equals(a.runStateTag(), b.runStateTag());
    }

    /**
     * Each PLC is healthy while connected and answering within the stale time: the watchdog's timeout when it
     * is on; when it is off, at least {@link #STALE_WITHOUT_WATCHDOG} (quiet PLCs are pinged only every two
     * seconds then). The watchdog holds a stale PLC's scene actuators at zero and releases them when it
     * answers again.
     */
    private void checkHealth() {
        Config current = config;
        Watchdog watchdog = current.watchdogOrDefault();
        long stale = Duration.ofMillis(watchdog.enabled() ? watchdog.timeoutMs()
            : Math.max(watchdog.timeoutMs(), STALE_WITHOUT_WATCHDOG.toMillis())).toNanos();
        long now = System.nanoTime();
        Set<String> plcs = new HashSet<>();
        for (ConnectionConfig c : current.connections()) {
            ConnectionWorker worker = workers.get(c.id());
            if (c.role() != Role.PLC || worker == null) {
                continue;
            }
            plcs.add(c.id());
            boolean connected = worker.isConnected();
            boolean healthy = connected && now - worker.lastActivity() <= stale;
            String cause = healthy ? null : connected
                ? "has not answered for more than " + stale / 1_000_000 + " ms"
                : "is not connected" + state.connection(c.id()).map(s -> s.error() == null ? "" : ": " + s.error()).orElse("");
            int holding = 0;
            if (!healthy && watchdog.enabled()) {
                holding = router.hold(c.id(), cause);
            } else {
                router.release(c.id());
            }
            PlcHealth.Status changed = health.update(c.id(), healthy, cause, holding);
            if (changed != null) {
                state.publish("health", c.id(), changed);
            }
        }
        for (String gone : health.retain(plcs)) {
            router.release(gone);
            state.publish("health", gone, null);
        }
    }

    /** How long a PLC may stay quiet before it counts as stale while the watchdog is off. */
    static final Duration STALE_WITHOUT_WATCHDOG = Duration.ofSeconds(5);

    /** Mappings to or from a scene tag that was removed from OIP's I/O list: they carry no values. */
    private static Map<String, String> inactive(Config config) {
        if (config.ioList() == null) {
            return Map.of();
        }
        String scene = config.scene().map(ConnectionConfig::id).orElse(null);
        Set<String> removed = new HashSet<>();
        config.ioList().tags().stream().filter(SceneTag::isRemoved).forEach(t -> removed.add(t.address()));
        Map<String, String> inactive = new java.util.HashMap<>();
        for (MappingConfig m : config.mappings()) {
            TagRef end = m.source().connectionId().equals(scene) ? m.source()
                : m.target().connectionId().equals(scene) ? m.target() : null;
            if (end != null && removed.contains(end.address())) {
                inactive.put(m.id(), "tag " + end.address() + " was removed from the I/O list");
            }
        }
        return inactive;
    }

    /** The scene's tags as the simulator lists them, or {@code null} when the driver browses them. */
    private static List<TagInfo> sceneTags(Config config) {
        return Simulator.of(config.simulator()).tags(config).orElse(null);
    }

    private static List<String> addedTags(Config config, String connectionId) {
        return config.tags().stream().filter(t -> t.connectionId().equals(connectionId)).map(AddedTag::address).toList();
    }

    private void stop(String connectionId) {
        ConnectionWorker worker = workers.remove(connectionId);
        if (worker != null) {
            worker.close();
        }
    }

    /** Pauses or resumes all propagation (not stored; the API stores it through the configuration). */
    public void pause(boolean paused) {
        apply(config.withPaused(paused));
    }

    // ---------------------------------------------------------------------------------------------
    // Called by the router
    // ---------------------------------------------------------------------------------------------

    void write(TagRef target, Object value, String mappingId) {
        ConnectionWorker worker = workers.get(target.connectionId());
        if (worker != null) {
            worker.write(target.address(), value, mappingId);
        }
    }

    void writeAll(String connectionId, Map<String, WriteQueue.Pending> batch) {
        ConnectionWorker worker = workers.get(connectionId);
        if (worker != null) {
            worker.writeAll(batch);
        }
    }

    void refresh(String connectionId, Collection<String> addresses) {
        ConnectionWorker worker = workers.get(connectionId);
        if (worker != null) {
            worker.refresh(addresses);
        }
    }

    Optional<PlcValueType> typeOf(TagRef ref) {
        ConnectionWorker worker = workers.get(ref.connectionId());
        Optional<PlcValueType> known = worker == null ? Optional.empty() : worker.type(ref.address());
        if (known.isPresent()) {
            return known;
        }
        return tag(ref).map(TagInfo::valueType).map(PlcValueType::valueOf);
    }

    String connectionName(String connectionId) {
        return config.connection(connectionId).map(ConnectionConfig::name).orElse(connectionId);
    }

    // ---------------------------------------------------------------------------------------------
    // Rules that need the drivers
    // ---------------------------------------------------------------------------------------------

    /** The listed tag (browsed or added), if known. */
    public Optional<TagInfo> tag(TagRef ref) {
        return state.tags(ref.connectionId()).stream().filter(t -> t.address().equals(ref.address())).findFirst();
    }

    /**
     * Checks a new or changed mapping against what the connections report: the tags must be listed, the
     * source readable (and not an output of the scene), the target writable, and the value types
     * convertible. Checks needing a connection that is not connected yet are skipped (the mapping then
     * waits and fails visibly if it cannot work).
     *
     * @throws ValidationException naming the broken rule
     */
    public void check(Config candidate, MappingConfig m) {
        ConnectionConfig source = candidate.connection(m.source().connectionId())
            .orElseThrow(() -> ValidationException.invalid("the source refers to an unknown connection"));
        ConnectionConfig target = candidate.connection(m.target().connectionId())
            .orElseThrow(() -> ValidationException.invalid("the target refers to an unknown connection"));
        Optional<TagInfo> sourceTag = listed(source, m.source());
        Optional<TagInfo> targetTag = listed(target, m.target());
        if (sourceTag.isPresent()) {
            TagInfo t = sourceTag.get();
            if (!t.readable()) {
                throw ValidationException.invalid(t.address() + " on '" + source.name() + "' is not readable");
            }
            if (source.role() == Role.SCENE && t.writable()) {
                throw ValidationException.invalid(t.address() + (t.name() == null ? "" : " (" + t.name() + ")")
                    + " is an output of the scene and can only be a target");
            }
        }
        if (targetTag.isPresent() && !targetTag.get().writable()) {
            TagInfo t = targetTag.get();
            throw ValidationException.invalid(t.address() + (t.name() == null ? "" : " (" + t.name() + ")") + " on '"
                + target.name() + "' is not writable" + (target.role() == Role.SCENE ? " (an input of the scene)" : ""));
        }
        PlcValueType sourceType = sourceTag.map(TagInfo::valueType).map(PlcValueType::valueOf)
            .or(() -> typeOf(m.source())).orElse(null);
        PlcValueType targetType = targetTag.map(TagInfo::valueType).map(PlcValueType::valueOf)
            .or(() -> typeOf(m.target())).orElse(null);
        PlcValueType reaching = sourceType;
        if (m.transformation() != null) {
            // The transformation decides what reaches the conversion: a number (checked as LREAL) or a boolean.
            reaching = switch (Transformations.validate(m.transformation(), TypeClass.of(sourceType))) {
                case NUMBER -> PlcValueType.LREAL;
                case BOOLEAN -> PlcValueType.BOOL;
                case UNKNOWN -> null;
            };
        }
        Conversion.compatible(reaching, targetType).ifPresent(reason -> {
            throw ValidationException.invalid(m.transformation() == null ? reason : "after the transformation: " + reason);
        });
    }

    /** The tag if listed; refuses unlisted tags on connected connections. */
    private Optional<TagInfo> listed(ConnectionConfig c, TagRef ref) {
        Optional<TagInfo> tag = tag(ref);
        if (tag.isPresent()) {
            return tag;
        }
        boolean connected = state.connection(c.id()).map(s -> s.status() == ConnectionState.Status.CONNECTED)
            .orElse(false);
        if (connected) {
            throw ValidationException.invalid("there is no tag " + ref.address() + " on '" + c.name() + "'"
                + (c.role() == Role.SCENE ? " (" + Simulator.of(config.simulator()).tagsHint() + ")"
                    : " (add it by address first)"));
        }
        return Optional.empty();
    }

    // ---------------------------------------------------------------------------------------------
    // Tag operations for the API
    // ---------------------------------------------------------------------------------------------

    /**
     * Lets the connection's driver check an address (when connected).
     *
     * @throws ValidationException with the driver's reason if it does not accept the address
     */
    public void checkAddress(String connectionId, String address) {
        ConnectionWorker worker = workers.get(connectionId);
        if (worker == null || !worker.isConnected()) {
            return;
        }
        boolean ok;
        try {
            ok = worker.call(c -> c.parseTagAddress(address).isPresent()).get(5, java.util.concurrent.TimeUnit.SECONDS);
        } catch (Exception e) {
            return;
        }
        if (!ok) {
            throw ValidationException.invalid("the driver of '" + connectionName(connectionId) + "' does not accept the "
                + "address " + address);
        }
    }

    /** Browses the connection again. */
    public void relist(String connectionId) {
        ConnectionWorker worker = workers.get(connectionId);
        if (worker != null) {
            worker.relist();
        }
    }

    /**
     * Reads one tag once (for tags without a mapping).
     *
     * @return the value, or {@code null} if it could not be read
     */
    public Object readOnce(TagRef ref) throws Exception {
        ConnectionWorker worker = workers.get(ref.connectionId());
        if (worker == null) {
            return null;
        }
        return worker.call(c -> {
            try {
                var response = c.readRequestBuilder().addTagAddress("t", worker.driverAddress(ref.address())).build().execute()
                    .get(5, java.util.concurrent.TimeUnit.SECONDS);
                return response.getResponseCode("t") == org.apache.plc4x.java.api.types.PlcResponseCode.OK
                    ? response.getPlcValue("t").getObject() : null;
            } catch (Exception e) {
                return null;
            }
        }).get(10, java.util.concurrent.TimeUnit.SECONDS);
    }

    @Override
    public synchronized void close() {
        ticker.shutdownNow();
        for (String id : List.copyOf(workers.keySet())) {
            stop(id);
        }
    }
}
