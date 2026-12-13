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

import com.toddysoft.simulationbridge.model.ConnectionConfig;
import com.toddysoft.simulationbridge.model.Role;
import com.toddysoft.simulationbridge.state.ConnectionState;
import com.toddysoft.simulationbridge.state.StateStore;
import com.toddysoft.simulationbridge.state.TagInfo;
import org.apache.plc4x.java.api.PlcConnection;
import org.apache.plc4x.java.api.exceptions.PlcConnectionException;
import org.apache.plc4x.java.api.messages.PlcBrowseItem;
import org.apache.plc4x.java.api.messages.PlcBrowseResponse;
import org.apache.plc4x.java.api.messages.PlcReadRequest;
import org.apache.plc4x.java.api.messages.PlcReadResponse;
import org.apache.plc4x.java.api.messages.PlcSubscriptionEvent;
import org.apache.plc4x.java.api.messages.PlcSubscriptionRequest;
import org.apache.plc4x.java.api.messages.PlcSubscriptionResponse;
import org.apache.plc4x.java.api.messages.PlcWriteRequest;
import org.apache.plc4x.java.api.messages.PlcWriteResponse;
import org.apache.plc4x.java.api.metadata.PlcConnectionMetadata;
import org.apache.plc4x.java.api.model.ArrayInfo;
import org.apache.plc4x.java.api.model.PlcSubscriptionHandle;
import org.apache.plc4x.java.api.model.PlcTag;
import org.apache.plc4x.java.api.types.PlcResponseCode;
import org.apache.plc4x.java.api.types.PlcValueType;
import org.apache.plc4x.java.api.value.PlcValue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.UnaryOperator;

/**
 * Owns one PLC4X connection: connects and reconnects with back-off, browses, reads its
 * source tags (change-of-state subscription plus a verification read once per second, or polling), and
 * writes its target tags from a coalescing {@link WriteQueue}. All PLC4X calls of the connection happen on
 * this worker's platform thread; the other methods only hand over work and are thread-safe.
 */
final class ConnectionWorker implements AutoCloseable {

    private static final Logger LOGGER = LoggerFactory.getLogger(ConnectionWorker.class);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration VERIFY_INTERVAL = Duration.ofSeconds(1);
    private static final Duration IDLE_PING = Duration.ofSeconds(2);
    /**
     * A connection that answers every read and write with an error code this long is reopened: some drivers
     * lose their channel without noticing and keep saying they are connected.
     */
    static final Duration UNANSWERED = Duration.ofSeconds(10);
    /** The scene's tags are listed again this often, so renamed, added and removed tags show. */
    private static final Duration SCENE_RELIST = Duration.ofSeconds(5);
    private static final Object WAKE = new Object();

    private final ConnectionConfig config;
    private final Drivers drivers;
    private final StateStore state;
    private final Router router;
    private final Backoff backoff;
    private final Thread thread;
    private final LinkedBlockingQueue<Object> commands = new LinkedBlockingQueue<>();
    private final WriteQueue writes = new WriteQueue();
    private final Pacer pacer;
    /** The scene's poll statistics, or {@code null} for a PLC connection. */
    private final SceneStats stats;
    /** Worker thread: the values shown in the last read, to notice whether a read brought changes. */
    private final Map<String, Object> lastShown = new java.util.HashMap<>();
    private boolean readChanged;
    private final Set<String> refresh = ConcurrentHashMap.newKeySet();
    private final Map<String, PlcValueType> types = new ConcurrentHashMap<>();
    /** The scene's run-state tag (read besides the sources), or {@code null}. */
    private final String runStateTag;
    /** How the tags are listed and addressed (by the driver, or by the scene's simulator). */
    private volatile SceneView view;

    private volatile boolean running = true;
    private volatile Set<String> sources = Set.of();
    private volatile List<String> addedTags;
    /** Elements the bridge lists for browsed arrays without element items: element address → element. */
    private volatile Map<String, Element> elements = Map.of();
    /** Tags read only to show their values (the scene's readable tags); empty for PLC connections. */
    private volatile Set<String> displayed = Set.of();

    // Worker-thread state.
    private PlcConnection connection;
    private ConnectionState.Capabilities capabilities = ConnectionState.Capabilities.NONE;
    private Set<String> subscribed = Set.of();
    private List<PlcSubscriptionHandle> handles = List.of();
    private boolean subscriptions;
    private long nextPoll;
    private long nextVerify;
    private volatile long lastActivity;
    /** Ping a quiet connection after this long; shorter while the watchdog is on. */
    private volatile long idlePingNanos = IDLE_PING.toNanos();
    private long nextAttempt;
    private long nextRelist = Long.MAX_VALUE / 2;
    private int failures;
    private String lastError;
    private Instant failingSince;
    private volatile long unansweredNanos;
    /** {@link System#nanoTime()} of the first request since the last good answer that only got errors, or 0. */
    private long unansweredSince;
    private PlcResponseCode unansweredCode;

    ConnectionWorker(ConnectionConfig config, List<String> addedTags, SceneView view, SceneStats stats, Drivers drivers,
                     StateStore state, Router router, Backoff backoff, Duration unanswered) {
        this.config = config;
        this.addedTags = List.copyOf(addedTags);
        this.view = view;
        this.pacer = new Pacer(config.pollIntervalMs());
        this.stats = stats;
        this.drivers = drivers;
        this.state = state;
        this.router = router;
        this.backoff = backoff;
        this.unansweredNanos = unanswered.toNanos();
        this.runStateTag = config.role() == Role.SCENE ? config.runStateTag() : null;
        this.thread = Thread.ofPlatform().daemon().name("bridge-" + config.name()).unstarted(this::loop);
    }

    void start() {
        state.connection(ConnectionState.connecting(config.id()));
        thread.start();
    }

    ConnectionConfig config() {
        return config;
    }

    /** The addresses of this connection that are sources of mappings. */
    void sources(Set<String> addresses) {
        sources = Set.copyOf(addresses);
        wake();
    }

    /** Tags the user added by address. */
    void addedTags(List<String> addresses) {
        addedTags = List.copyOf(addresses);
        commands.offer(Command.RELIST);
    }

    /** How the tags are listed and addressed from now on (the scene's imported tags changed). */
    void view(SceneView newView) {
        view = newView;
        commands.offer(Command.RELIST);
    }

    /** When the connection last answered (a value, a write or a ping), in {@link System#nanoTime()}. */
    long lastActivity() {
        return lastActivity;
    }

    void unanswered(Duration value) {
        unansweredNanos = value.toNanos();
    }

    /** How long a quiet connection waits before it is pinged. */
    void idlePing(java.time.Duration interval) {
        idlePingNanos = interval.toNanos();
        wake();
    }

    /** The address the driver understands for a listed address. */
    String driverAddress(String address) {
        return view.addressing().apply(address);
    }

    /** Reads these source addresses as soon as possible and propagates their values even if unchanged. */
    void refresh(Collection<String> addresses) {
        refresh.addAll(addresses);
        wake();
    }

    /** Queues a write; replaces a pending write of the same address. */
    void write(String address, Object value, String mappingId) {
        writes.put(address, value, mappingId);
        wake();
    }

    /** Queues writes that belong together (address → pending), so that they go out in one request. */
    void writeAll(Map<String, WriteQueue.Pending> batch) {
        writes.putAll(batch);
        wake();
    }

    /** The value type of an address, if known (browsed, parsed or read). */
    Optional<PlcValueType> type(String address) {
        PlcValueType type = types.get(address);
        return type == null || type == PlcValueType.NULL ? Optional.empty() : Optional.of(type);
    }

    boolean isConnected() {
        return state.connection(config.id()).map(s -> s.status() == ConnectionState.Status.CONNECTED).orElse(false);
    }

    private void wake() {
        commands.offer(WAKE);
    }

    private enum Command {
        RELIST
    }

    /** Work that needs the PLC4X connection, run on the worker's thread. */
    private record Call<T>(java.util.function.Function<PlcConnection, T> work, java.util.concurrent.CompletableFuture<T> result) {
        void run(PlcConnection connection) {
            if (connection == null) {
                result.completeExceptionally(new IllegalStateException("not connected"));
                return;
            }
            try {
                result.complete(work.apply(connection));
            } catch (RuntimeException | LinkageError e) {
                result.completeExceptionally(e);
            }
        }
    }

    /** Runs work with the connection on the worker's thread; fails if not connected. */
    <T> java.util.concurrent.CompletableFuture<T> call(java.util.function.Function<PlcConnection, T> work) {
        java.util.concurrent.CompletableFuture<T> result = new java.util.concurrent.CompletableFuture<>();
        commands.offer(new Call<>(work, result));
        return result;
    }

    /** Lists the tags again (browse plus added tags). */
    void relist() {
        commands.offer(Command.RELIST);
    }

    /** The addresses this worker reads: the mapping sources, the run-state tag and the tags shown with values. */
    private Set<String> readSet() {
        Set<String> wanted = sources;
        Set<String> shown = displayed;
        if ((runStateTag == null || wanted.contains(runStateTag)) && wanted.containsAll(shown)) {
            return wanted;
        }
        Set<String> all = new java.util.HashSet<>(wanted);
        if (runStateTag != null) {
            all.add(runStateTag);
        }
        all.addAll(shown);
        return Set.copyOf(all);
    }

    @Override
    public void close() {
        boolean wasRunning = running;
        running = false;
        thread.interrupt();
        try {
            thread.join(REQUEST_TIMEOUT.toMillis() * 2);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        disconnect();
        sceneRunning(null);
        state.retainTagValues(config.id(), Set.of());
        if (wasRunning) {
            LOGGER.info("connection '{}' closed", config.name());
        }
    }

    // ---------------------------------------------------------------------------------------------
    // The loop
    // ---------------------------------------------------------------------------------------------

    private void loop() {
        if (view.tags() != null) {
            // the scene's tags come from the configuration: list them before (and without) a connection
            listTags();
        }
        while (running) {
            try {
                if (connection == null) {
                    if (System.nanoTime() >= nextAttempt) {
                        connect();
                    }
                } else {
                    work();
                }
                waitForWork();
            } catch (InterruptedException e) {
                if (!running) {
                    return;
                }
            } catch (VirtualMachineError e) {
                throw e;
            } catch (Throwable e) {
                // Drivers can throw Errors too (a missing library: NoClassDefFoundError); the worker must
                // survive them, report and retry like any other failure.
                LOGGER.error("connection '{}': unexpected error", config.name(), e);
                failed(driverError(e));
            }
        }
    }

    private void waitForWork() throws InterruptedException {
        long now = System.nanoTime();
        long until;
        if (connection == null) {
            until = nextAttempt;
        } else {
            until = Math.min(nextPoll, nextVerify);
            until = Math.min(until, lastActivity + idlePingNanos);
            until = Math.min(until, nextRelist);
        }
        long wait = Math.max(0, until - now);
        if (!writes.isEmpty() || !refresh.isEmpty()) {
            wait = 0;
        }
        Object command = wait == 0 ? commands.poll() : pacer.await(commands, now + wait);
        while (command != null) {
            if (command == Command.RELIST && (connection != null || view.tags() != null)) {
                listTags();
            } else if (command instanceof Call<?> call) {
                call.run(connection);
            }
            command = commands.poll();
        }
    }

    private void connect() {
        try {
            connection = drivers.open(config.connectionString());
        } catch (DriverMissingException e) {
            connection = null;
            state.connection(new ConnectionState(config.id(), ConnectionState.Status.DRIVER_MISSING, e.getMessage(),
                Instant.now(), null, ConnectionState.Capabilities.NONE));
            router.connectionFailing(config.id(), e.getMessage());
            nextAttempt = System.nanoTime() + Duration.ofSeconds(30).toNanos();
            return;
        } catch (PlcConnectionException | RuntimeException e) {
            connection = null;
            failed(scrub(message(e)));
            return;
        } catch (LinkageError e) {
            connection = null;
            LOGGER.error("connection '{}': the driver could not be loaded completely", config.name(), e);
            failed(driverError(e));
            return;
        }
        PlcConnectionMetadata metadata = connection.getMetadata();
        capabilities = new ConnectionState.Capabilities(metadata.isReadSupported(), metadata.isWriteSupported(),
            metadata.isSubscribeSupported(), metadata.isBrowseSupported());
        subscriptions = capabilities.subscribe() && !view.polled();
        subscribed = Set.of();
        handles = List.of();
        failures = 0;
        failingSince = null;
        LOGGER.info("connection '{}' connected ({}; read={}, write={}, subscribe={}, browse={})", config.name(),
            Drivers.protocolOf(config.connectionString()), capabilities.read(), capabilities.write(),
            capabilities.subscribe(), capabilities.browse());
        listTags();
        state.connection(new ConnectionState(config.id(), ConnectionState.Status.CONNECTED, null, Instant.now(), null,
            capabilities));
        lastActivity = System.nanoTime();
        nextPoll = System.nanoTime();
        nextVerify = System.nanoTime() + VERIFY_INTERVAL.toNanos();
        nextRelist = config.role() == Role.SCENE ? System.nanoTime() + SCENE_RELIST.toNanos() : Long.MAX_VALUE / 2;
        refresh.addAll(readSet());
        router.connected(config.id());
    }

    private void work() {
        if (!connection.isConnected()) {
            failed("the connection was lost");
            return;
        }
        long now = System.nanoTime();
        if (!writes.isEmpty()) {
            flushWrites();
            if (connection == null) {
                return;
            }
        }
        Set<String> wanted = readSet();
        if (subscriptions && !wanted.equals(subscribed)) {
            resubscribe(wanted);
            if (connection == null) {
                return;
            }
        }
        if (!refresh.isEmpty()) {
            List<String> addresses = new ArrayList<>(refresh);
            refresh.removeAll(addresses);
            addresses.retainAll(wanted);
            if (!addresses.isEmpty()) {
                read(addresses, true);
            }
        } else if (!subscriptions && now >= nextPoll && !wanted.isEmpty()) {
            read(wanted, false);
            nextPoll = now + Duration.ofMillis(config.pollIntervalMs()).toNanos();
        } else if (subscriptions && now >= nextVerify && !wanted.isEmpty()) {
            read(wanted, false);
            nextVerify = now + VERIFY_INTERVAL.toNanos();
        } else if (!subscriptions && wanted.isEmpty()) {
            nextPoll = now + Duration.ofMillis(config.pollIntervalMs()).toNanos();
        }
        if (connection != null && unansweredSince != 0 && System.nanoTime() - unansweredSince > unansweredNanos) {
            failed("no read or write answered for " + Duration.ofNanos(unansweredNanos).toMillis() + " ms ("
                + unansweredCode + ")");
            return;
        }
        if (connection != null && System.nanoTime() >= nextRelist) {
            listTags();
            nextRelist = System.nanoTime() + SCENE_RELIST.toNanos();
        }
        if (connection != null && System.nanoTime() - lastActivity > idlePingNanos) {
            ping();
        }
        if (subscriptions) {
            nextPoll = Long.MAX_VALUE / 2;
        }
        if (wanted.isEmpty()) {
            nextVerify = System.nanoTime() + VERIFY_INTERVAL.toNanos();
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Tags
    // ---------------------------------------------------------------------------------------------

    /** How deep {@link #browsed} follows children; deeper items are not listed. */
    private static final int MAX_BROWSE_DEPTH = 32;
    /** Arrays with more elements than this get no element tags (they would swamp the list). */
    private static final int MAX_ARRAY_ELEMENTS = 1024;

    /**
     * An element of a browsed array, read out of the array's value. PLC4X has no driver-neutral address
     * for an element, so the bridge cannot write one; drivers that can list their elements as items.
     *
     * @param array  the array's address
     * @param offset the element's position in the array's value (index minus lower bound)
     */
    private record Element(String array, int offset) {
    }

    /**
     * Lists a browsed item and its children. An item without a tag (a folder, a data block) is no tag itself,
     * only its children are; a child is named by its path from the top ("Motor.speed").
     */
    private void browsed(PlcBrowseItem item, List<String> parent, Map<String, TagInfo> tags,
                         Map<String, Element> found, int depth) {
        List<String> path = new ArrayList<>(parent);
        String name = item.getName();
        String prefix = String.join(".", parent) + ".";
        if (name != null && !parent.isEmpty() && name.startsWith(prefix)) {
            // some drivers name children by their full path
            name = name.substring(prefix.length());
        }
        if (name != null && !name.isEmpty()) {
            path.add(name);
        }
        PlcTag tag = item.getTag();
        if (tag != null && tag.getAddressString() != null) {
            String address = tag.getAddressString();
            PlcValueType type = tag.getPlcValueType();
            if (type != null && type != PlcValueType.NULL) {
                types.put(address, type);
            }
            tags.putIfAbsent(address, new TagInfo(address, path.isEmpty() ? null : String.join(".", path),
                typeName(type), item.isReadable(), item.isWritable(), TagInfo.BROWSED, path.isEmpty() ? null : path,
                item.isArray() || !tag.getArrayInfo().isEmpty()));
            if (item.getChildren() == null || item.getChildren().isEmpty()) {
                elements(item, tag, path, tags, found);
            }
        }
        Map<String, PlcBrowseItem> children = item.getChildren();
        if (children != null && depth < MAX_BROWSE_DEPTH) {
            for (PlcBrowseItem child : children.values()) {
                if (child != null) {
                    browsed(child, path, tags, found, depth + 1);
                }
            }
        }
    }

    /**
     * Lists the elements of a one-dimensional array that the driver lists without element items, as
     * {@code <array address>[i]}, read-only.
     */
    private void elements(PlcBrowseItem item, PlcTag tag, List<String> path, Map<String, TagInfo> tags,
                          Map<String, Element> found) {
        List<ArrayInfo> dimensions = item.getArrayInformation();
        if (dimensions == null || dimensions.isEmpty()) {
            dimensions = tag.getArrayInfo();
        }
        if (dimensions == null || dimensions.size() != 1 || path.isEmpty()) {
            return;
        }
        ArrayInfo info = dimensions.get(0);
        int lower = info.getLowerBound();
        int upper = info.getUpperBound();
        if (upper < lower || (long) upper - lower + 1 > MAX_ARRAY_ELEMENTS) {
            return;
        }
        String address = tag.getAddressString();
        PlcValueType type = tag.getPlcValueType();
        String elementType = type == PlcValueType.List || type == PlcValueType.Struct ? null : typeName(type);
        String name = String.join(".", path);
        for (int i = lower; i <= upper; i++) {
            String element = address + "[" + i + "]";
            if (tags.containsKey(element)) {
                continue;
            }
            List<String> elementPath = new ArrayList<>(path);
            elementPath.add("[" + i + "]");
            if (elementType != null) {
                types.put(element, type);
            }
            found.put(element, new Element(address, i - lower));
            tags.put(element, new TagInfo(element, name + "[" + i + "]", elementType, item.isReadable(), false,
                TagInfo.BROWSED, elementPath, false));
        }
    }

    private void listTags() {
        Map<String, TagInfo> tags = new LinkedHashMap<>();
        Map<String, Element> found = new LinkedHashMap<>();
        SceneView current = view;
        if (current.tags() != null) {
            for (TagInfo t : current.tags()) {
                tags.put(t.address(), t);
                if (t.valueType() != null) {
                    types.put(t.address(), PlcValueType.valueOf(t.valueType()));
                }
            }
        } else if (capabilities.browse() && config.browse()) {
            try {
                PlcBrowseResponse response = connection.browseRequestBuilder().addQuery("all", config.browseQuery())
                    .build().execute().get(REQUEST_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
                if (response.getResponseCode("all") == PlcResponseCode.OK) {
                    for (PlcBrowseItem item : response.getValues("all")) {
                        browsed(item, List.of(), tags, found, 0);
                    }
                } else {
                    LOGGER.warn("connection '{}': browsing answered {}", config.name(), response.getResponseCode("all"));
                }
            } catch (Exception e) {
                LOGGER.warn("connection '{}': browsing failed: {}", config.name(), scrub(message(e)));
            }
        }
        if (config.role() == Role.PLC) {
            for (String address : addedTags) {
                if (tags.containsKey(address)) {
                    continue;
                }
                PlcValueType type = connection.parseTagAddress(address).map(PlcTag::getPlcValueType).orElse(null);
                if (type != null && type != PlcValueType.NULL) {
                    types.put(address, type);
                }
                tags.put(address, new TagInfo(address, null, typeName(type), true, true, TagInfo.ADDED, null, false));
            }
        }
        if (config.role() == Role.SCENE) {
            Set<String> shown = new java.util.HashSet<>();
            tags.values().stream().filter(TagInfo::readable).forEach(t -> shown.add(t.address()));
            if (!shown.equals(displayed)) {
                displayed = Set.copyOf(shown);
                state.retainTagValues(config.id(), displayed);
            }
        }
        if (!found.equals(elements)) {
            elements = Map.copyOf(found);
            subscribed = Set.of(); // the arrays to subscribe to may have changed
        }
        state.tags(config.id(), new ArrayList<>(tags.values()));
    }

    /**
     * The addresses to ask the driver for (an element's array; the driver's address of a scene address), each
     * with the listed addresses it serves.
     */
    private Map<String, List<String>> physical(Collection<String> addresses) {
        Map<String, Element> known = elements;
        UnaryOperator<String> addressing = view.addressing();
        Map<String, List<String>> physical = new LinkedHashMap<>();
        for (String address : addresses) {
            Element element = known.get(address);
            physical.computeIfAbsent(addressing.apply(element == null ? address : element.array()),
                k -> new ArrayList<>()).add(address);
        }
        return physical;
    }

    private static String typeName(PlcValueType type) {
        return type == null || type == PlcValueType.NULL ? null : type.name();
    }

    // ---------------------------------------------------------------------------------------------
    // Reading
    // ---------------------------------------------------------------------------------------------

    private void read(Collection<String> addresses, boolean force) {
        Map<String, List<String>> physical = physical(addresses);
        PlcReadRequest.Builder builder = connection.readRequestBuilder();
        for (String address : physical.keySet()) {
            builder.addTagAddress(address, address);
        }
        PlcReadResponse response;
        try {
            response = builder.build().execute().get(REQUEST_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            failed("read failed: " + scrub(message(e)));
            return;
        }
        // Only a good value shows the endpoint is alive: drivers such as factory-io-web answer every tag
        // with an error code when the server is gone, and then the idle ping must find out.
        readChanged = false;
        answers(physical.keySet().stream().map(response::getResponseCode).toList());
        router.together(() -> {
            for (Map.Entry<String, List<String>> entry : physical.entrySet()) {
                PlcResponseCode code = response.getResponseCode(entry.getKey());
                PlcValue value = code == PlcResponseCode.OK ? response.getPlcValue(entry.getKey()) : null;
                for (String address : entry.getValue()) {
                    deliver(address, code, value, force);
                }
            }
        });
        if (stats != null && !force) {
            stats.polled(System.nanoTime(), readChanged);
        }
    }

    private void deliver(String address, PlcResponseCode code, PlcValue value, boolean force) {
        Element element = elements.get(address);
        if (element != null && code == PlcResponseCode.OK && value != null) {
            if (value.isList() && element.offset() < value.getLength()) {
                value = value.getIndex(element.offset());
            } else {
                code = PlcResponseCode.INVALID_ADDRESS;
                value = null;
            }
        }
        if (displayed.contains(address)) {
            Object shown = code == PlcResponseCode.OK && value != null ? value.getObject() : null;
            state.tagValue(config.id(), address, shown);
            if (!java.util.Objects.equals(lastShown.put(address, shown), shown)) {
                readChanged = true;
            }
        }
        if (address.equals(runStateTag)) {
            sceneRunning(code == PlcResponseCode.OK && value != null ? value.getBoolean() : null);
        }
        if (!sources.contains(address)) {
            return;
        }
        if (code == PlcResponseCode.OK && value != null) {
            if (value.getPlcValueType() != null && value.getPlcValueType() != PlcValueType.NULL) {
                types.putIfAbsent(address, value.getPlcValueType());
            }
            router.source(config.id(), address, SourceValue.of(value), force);
        } else {
            router.sourceFailed(config.id(), address, code);
        }
    }

    private void resubscribe(Set<String> wanted) {
        if (!handles.isEmpty()) {
            try {
                connection.unsubscriptionRequestBuilder().addHandles(handles).build().execute()
                    .get(REQUEST_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
            } catch (Exception e) {
                LOGGER.debug("connection '{}': unsubscribe failed: {}", config.name(), message(e));
            }
            handles = List.of();
        }
        subscribed = Set.copyOf(wanted);
        if (wanted.isEmpty()) {
            return;
        }
        Map<String, List<String>> physical = physical(wanted);
        PlcSubscriptionRequest.Builder builder = connection.subscriptionRequestBuilder();
        for (String address : physical.keySet()) {
            builder.addChangeOfStateTagAddress(address, address);
        }
        builder.setConsumer(this::event);
        try {
            PlcSubscriptionResponse response = builder.build().execute()
                .get(REQUEST_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
            List<PlcSubscriptionHandle> list = new ArrayList<>();
            for (Map.Entry<String, List<String>> entry : physical.entrySet()) {
                PlcResponseCode code = response.getResponseCode(entry.getKey());
                if (code == PlcResponseCode.OK) {
                    list.add(response.getSubscriptionHandle(entry.getKey()));
                } else {
                    entry.getValue().forEach(address -> router.sourceFailed(config.id(), address, code));
                }
            }
            handles = list;
        } catch (Exception e) {
            LOGGER.warn("connection '{}': subscribing failed ({}), polling instead", config.name(), scrub(message(e)));
            subscriptions = false;
            nextPoll = System.nanoTime();
        }
    }

    /** Called by the driver's subscription thread. */
    private void event(PlcSubscriptionEvent event) {
        if (!running) {
            return;
        }
        Map<String, List<String>> physical = physical(readSet());
        router.together(() -> {
            for (String name : event.getTagNames()) {
                PlcResponseCode code = event.getResponseCode(name);
                PlcValue value = code == PlcResponseCode.OK ? event.getPlcValue(name) : null;
                for (String address : physical.getOrDefault(name, List.of())) {
                    deliver(address, code, value, false);
                }
            }
        });
    }

    // ---------------------------------------------------------------------------------------------
    // Writing
    // ---------------------------------------------------------------------------------------------

    private void flushWrites() {
        Map<String, WriteQueue.Pending> batch = writes.drain();
        Map<String, Element> known = elements;
        batch.entrySet().removeIf(entry -> {
            if (!known.containsKey(entry.getKey())) {
                return false;
            }
            router.written(entry.getValue().mappingId(), entry.getValue().value(), PlcResponseCode.INVALID_ADDRESS,
                "an element of an array cannot be written on its own");
            return true;
        });
        if (batch.isEmpty()) {
            return;
        }
        PlcWriteRequest.Builder builder = connection.writeRequestBuilder();
        UnaryOperator<String> addressing = view.addressing();
        for (Map.Entry<String, WriteQueue.Pending> entry : batch.entrySet()) {
            builder.addTagAddress(entry.getKey(), addressing.apply(entry.getKey()), entry.getValue().value());
        }
        PlcWriteResponse response;
        try {
            response = builder.build().execute().get(REQUEST_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            for (WriteQueue.Pending p : batch.values()) {
                router.written(p.mappingId(), p.value(), PlcResponseCode.REMOTE_ERROR, scrub(message(e)));
            }
            failed("write failed: " + scrub(message(e)));
            return;
        }
        answers(batch.keySet().stream().map(response::getResponseCode).toList());
        for (Map.Entry<String, WriteQueue.Pending> entry : batch.entrySet()) {
            router.written(entry.getValue().mappingId(), entry.getValue().value(),
                response.getResponseCode(entry.getKey()), null);
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Health
    // ---------------------------------------------------------------------------------------------

    /** Errors that say the PLC did not handle the request, as opposed to errors about a tag. */
    private static final Set<PlcResponseCode> UNHANDLED = Set.of(PlcResponseCode.REMOTE_ERROR,
        PlcResponseCode.INTERNAL_ERROR, PlcResponseCode.REMOTE_BUSY, PlcResponseCode.NOT_READY);

    /**
     * Notes the codes of one answered request: any good code shows the connection works; only unhandled
     * errors start (or continue) the time after which {@link #work} reopens the connection.
     */
    private void answers(Collection<PlcResponseCode> codes) {
        if (codes.contains(PlcResponseCode.OK)) {
            lastActivity = System.nanoTime();
            unansweredSince = 0;
            return;
        }
        Optional<PlcResponseCode> unhandled = codes.stream().filter(UNHANDLED::contains).findFirst();
        if (unhandled.isPresent() && unansweredSince == 0) {
            unansweredSince = System.nanoTime();
            unansweredCode = unhandled.get();
        }
    }

    private void ping() {
        try {
            connection.ping().get(REQUEST_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
            lastActivity = System.nanoTime();
        } catch (ExecutionException e) {
            // Drivers without ping answer "not supported": that is not a failure.
            if (message(e).toLowerCase().contains("not supported")) {
                lastActivity = System.nanoTime();
            } else {
                failed("ping failed: " + scrub(message(e)));
            }
        } catch (TimeoutException e) {
            failed("ping timed out");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void failed(String error) {
        disconnect();
        sceneRunning(null);
        state.retainTagValues(config.id(), Set.of());
        failures++;
        Duration delay = backoff.delay(failures);
        nextAttempt = System.nanoTime() + delay.toNanos();
        if (failingSince == null) {
            failingSince = Instant.now();
        }
        if (!error.equals(lastError) || failures == 1) {
            LOGGER.warn("connection '{}' failing: {} (next attempt in {} ms)", config.name(), error, delay.toMillis());
        }
        lastError = error;
        state.connection(new ConnectionState(config.id(), ConnectionState.Status.FAILING, error, failingSince,
            Instant.now().plus(delay), ConnectionState.Capabilities.NONE));
        router.connectionFailing(config.id(), error);
    }

    private void disconnect() {
        PlcConnection c = connection;
        connection = null;
        unansweredSince = 0;
        subscribed = Set.of();
        handles = List.of();
        if (c != null) {
            try {
                c.close();
            } catch (Exception e) {
                LOGGER.debug("connection '{}': closing failed: {}", config.name(), message(e));
            }
        }
    }

    /** The scene's run state from its run-state tag; {@code null} when unknown. */
    private void sceneRunning(Boolean running) {
        if (runStateTag != null) {
            state.updateBridge(b -> b.withSceneRunning(running));
        }
    }

    /** The message for an Error from a driver, with a hint for the usual cause. */
    private String driverError(Throwable e) {
        String text = e.getClass().getSimpleName() + ": " + scrub(message(e));
        return e instanceof LinkageError
            ? "driver error: " + text + " (a library the driver needs is probably missing from drivers/)"
            : "internal error: " + text;
    }

    /** Removes this connection's secrets from a driver's message. */
    private String scrub(String text) {
        return com.toddysoft.simulationbridge.web.Secrets.scrub(text, config.connectionString());
    }

    static String message(Throwable t) {
        Throwable root = t;
        while ((root instanceof ExecutionException || root instanceof java.util.concurrent.CompletionException)
            && root.getCause() != null) {
            root = root.getCause();
        }
        String message = root.getMessage();
        return message == null ? root.getClass().getSimpleName() : message;
    }

    /** Sorted unique addresses, for logs. */
    static Set<String> sorted(Collection<String> addresses) {
        return new LinkedHashSet<>(new java.util.TreeSet<>(addresses));
    }
}
