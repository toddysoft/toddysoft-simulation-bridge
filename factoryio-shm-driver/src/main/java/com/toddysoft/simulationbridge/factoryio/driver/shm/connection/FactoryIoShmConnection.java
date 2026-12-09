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

package com.toddysoft.simulationbridge.factoryio.driver.shm.connection;

import com.toddysoft.simulationbridge.factoryio.engineio.BlockId;
import com.toddysoft.simulationbridge.factoryio.engineio.DataType;
import com.toddysoft.simulationbridge.factoryio.engineio.MemoryBit;
import com.toddysoft.simulationbridge.factoryio.engineio.MemoryFloat;
import com.toddysoft.simulationbridge.factoryio.engineio.MemoryGroup;
import com.toddysoft.simulationbridge.factoryio.engineio.MemoryInt;
import com.toddysoft.simulationbridge.factoryio.engineio.MemoryMap;
import com.toddysoft.simulationbridge.factoryio.engineio.MemoryMapException;
import com.toddysoft.simulationbridge.factoryio.engineio.MemoryMapOptions;
import com.toddysoft.simulationbridge.factoryio.engineio.MemoryMapTimeoutException;
import com.toddysoft.simulationbridge.factoryio.engineio.MemoryPoint;
import com.toddysoft.simulationbridge.factoryio.engineio.shm.SharedMemory;
import com.toddysoft.simulationbridge.factoryio.driver.shm.config.FactoryIoShmConfiguration;
import com.toddysoft.simulationbridge.factoryio.driver.web.catalogue.Catalogue;
import com.toddysoft.simulationbridge.factoryio.driver.web.catalogue.TagInfo;
import com.toddysoft.simulationbridge.factoryio.driver.web.connection.IsolatingConsumers;
import com.toddysoft.simulationbridge.factoryio.driver.web.connection.Requests;
import com.toddysoft.simulationbridge.factoryio.driver.web.connection.ResultTransitions;
import com.toddysoft.simulationbridge.factoryio.driver.web.tag.Direction;
import com.toddysoft.simulationbridge.factoryio.driver.web.tag.FactoryIoTag;
import com.toddysoft.simulationbridge.factoryio.driver.web.tag.FactoryIoTagHandler;
import com.toddysoft.simulationbridge.factoryio.driver.web.tag.FactoryIoValueHandler;
import com.toddysoft.simulationbridge.factoryio.driver.web.tag.Mode;
import com.toddysoft.simulationbridge.factoryio.driver.web.tag.TagType;
import com.toddysoft.simulationbridge.factoryio.driver.web.tag.TagValues;
import org.apache.plc4x.java.api.exceptions.PlcConnectionException;
import org.apache.plc4x.java.api.exceptions.PlcRuntimeException;
import org.apache.plc4x.java.api.messages.PlcBrowseRequest;
import org.apache.plc4x.java.api.messages.PlcBrowseRequestInterceptor;
import org.apache.plc4x.java.api.messages.PlcBrowseResponse;
import org.apache.plc4x.java.api.messages.PlcPingRequest;
import org.apache.plc4x.java.api.messages.PlcPingResponse;
import org.apache.plc4x.java.api.messages.PlcReadRequest;
import org.apache.plc4x.java.api.messages.PlcReadResponse;
import org.apache.plc4x.java.api.messages.PlcSubscriptionEvent;
import org.apache.plc4x.java.api.messages.PlcSubscriptionRequest;
import org.apache.plc4x.java.api.messages.PlcSubscriptionResponse;
import org.apache.plc4x.java.api.model.PlcConsumerRegistration;
import org.apache.plc4x.java.api.model.PlcSubscriptionHandle;
import org.apache.plc4x.java.api.model.PlcTag;
import org.apache.plc4x.java.api.messages.PlcWriteRequest;
import org.apache.plc4x.java.api.messages.PlcWriteResponse;
import org.apache.plc4x.java.api.types.ConnectionStateChangeType;
import org.apache.plc4x.java.api.types.PlcResponseCode;
import org.apache.plc4x.java.api.value.PlcValue;
import org.apache.plc4x.java.spi.drivers.messages.DefaultPlcPingResponse;
import org.apache.plc4x.java.spi.drivers.messages.DefaultPlcReadResponse;
import org.apache.plc4x.java.spi.drivers.messages.DefaultPlcWriteResponse;
import org.apache.plc4x.java.spi.drivers.messages.items.DefaultPlcResponseItem;
import org.apache.plc4x.java.spi.drivers.messages.items.PlcResponseItem;
import org.apache.plc4x.java.spi.drivers.tags.PlcTagHandler;
import org.apache.plc4x.java.spi.values.PlcValueHandler;
import org.apache.plc4x.java.utils.auditlog.api.AuditLog;
import org.apache.plc4x.java.utils.subscriptionemulation.PollingSubscriptionConnectionBase;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * A PLC4X connection to Factory I/O through Engine I/O shared memory (engineio's {@link MemoryMap}).
 *
 * <p><b>Scene.</b> Only named points of the input and output groups of type bit, int and float are
 * tags, with the Engine I/O address as their address and the same address syntax and response codes
 * as the Web API driver. The tag list is taken from the names after every synchronization.
 *
 * <p><b>Requests.</b> A read is one {@code update()} (about 30 µs), then the values; a write runs one
 * {@code update()} (so that engineio's cache is current: it ignores setting a value equal to the cached
 * one), sets the points and runs another {@code update()}. Inputs are refused with {@code ACCESS_DENIED}; write modes
 * other than {@code normal} (Web API only) with {@code UNSUPPORTED}. A mutex timeout gives every
 * tag {@code REMOTE_BUSY}: if it hits the first synchronization of a write nothing is written; if it
 * hits the second, engineio keeps the values pending and writes them with the next synchronization.
 * An abandoned mutex is treated as acquired and logged as a warning.
 *
 * <p><b>Threading.</b> All methods are safe from any thread. Requests run one at a time on a platform
 * thread owned by the connection (engineio requires platform threads); each connection has its own
 * {@code MemoryMap}. {@link #close()} stops polling, completes a queued request with
 * {@code REMOTE_ERROR}, closes the map and makes later requests fail.
 */
public class FactoryIoShmConnection extends PollingSubscriptionConnectionBase<FactoryIoShmConfiguration> {

    private static final Logger LOGGER = LoggerFactory.getLogger(FactoryIoShmConnection.class);
    private static final AtomicInteger THREADS = new AtomicInteger();

    private static final Set<BlockId> BLOCKS = Set.of(
        new BlockId(MemoryGroup.INPUT, DataType.BIT), new BlockId(MemoryGroup.INPUT, DataType.INT),
        new BlockId(MemoryGroup.INPUT, DataType.FLOAT), new BlockId(MemoryGroup.OUTPUT, DataType.BIT),
        new BlockId(MemoryGroup.OUTPUT, DataType.INT), new BlockId(MemoryGroup.OUTPUT, DataType.FLOAT));

    private final Function<MemoryMapOptions, MemoryMap> opener;
    private final PlcTagHandler tagHandler = new FactoryIoTagHandler();
    private final PlcValueHandler valueHandler = new FactoryIoValueHandler();
    private final ExecutorService executor;
    private final ResultTransitions transitions = new ResultTransitions("factory-io-shm", LOGGER);

    private volatile MemoryMap map;
    private volatile Catalogue catalogue = Catalogue.empty();
    private volatile boolean connected;
    private volatile boolean closed;

    /** A connection to the local Factory I/O's shared memory (Windows, same session). */
    public FactoryIoShmConnection(FactoryIoShmConfiguration configuration, AuditLog auditLog) {
        this(configuration, MemoryMap::open, auditLog);
    }

    /** A connection to the given shared memory (tests: engineio's {@code HeapSharedMemory}). */
    FactoryIoShmConnection(FactoryIoShmConfiguration configuration, SharedMemory sharedMemory, AuditLog auditLog) {
        this(configuration, options -> new MemoryMap(sharedMemory, options), auditLog);
    }

    private FactoryIoShmConnection(FactoryIoShmConfiguration configuration, Function<MemoryMapOptions, MemoryMap> opener,
                                   AuditLog auditLog) {
        super(configuration, null, auditLog);
        this.opener = opener;
        this.executor = Executors.newCachedThreadPool(runnable -> {
            Thread thread = new Thread(runnable, "factory-io-shm-" + THREADS.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
    }

    /** The tag list as of the last synchronization (never {@code null}). */
    public Catalogue getCatalogue() {
        return catalogue;
    }

    // ---------------------------------------------------------------------------------------------
    // Lifecycle
    // ---------------------------------------------------------------------------------------------

    @Override
    protected void onConnect() throws PlcConnectionException {
        if (closed) {
            throw new PlcConnectionException("factory-io-shm connection is closed");
        }
        if (connected) {
            return;
        }
        MemoryMapOptions options = MemoryMapOptions.builder()
            .syncedBlocks(BLOCKS)
            .lockTimeout(Duration.ofMillis(Math.max(1, configuration.getLockTimeoutMs())))
            .abandonedHandler(() -> LOGGER.warn("factory-io-shm: the Engine I/O mutex was abandoned (a program "
                + "holding it ended without releasing it); treated as acquired"))
            .build();
        MemoryMap newMap;
        try {
            newMap = opener.apply(options);
        } catch (UnsupportedOperationException e) {
            throw new PlcConnectionException("factory-io-shm: Engine I/O shared memory is only available on Windows, "
                + "in the session running Factory I/O (" + e.getMessage() + "). From another machine or "
                + "operating system use the Web API driver: factory-io-web://<host>", e);
        } catch (MemoryMapException e) {
            throw new PlcConnectionException("factory-io-shm: cannot open the Engine I/O shared memory: "
                + e.getMessage(), e);
        }
        try {
            // The first synchronization runs on a platform thread, as engineio requires.
            CompletableFuture.runAsync(() -> sync(newMap), executor).join();
        } catch (CompletionException e) {
            newMap.close();
            Throwable cause = e.getCause();
            throw new PlcConnectionException("factory-io-shm: first synchronization failed: " + cause.getMessage(), cause);
        }
        map = newMap;
        connected = true;
        LOGGER.info("factory-io-shm: {} named tags", catalogue.size());
        fireConnectionStateChanged(ConnectionStateChangeType.CONNECTED, "factory-io-shm");
    }

    @Override
    public boolean isConnected() {
        return connected && !closed;
    }

    @Override
    public void close() throws Exception {
        if (closed) {
            return;
        }
        closed = true;
        connected = false;
        try {
            super.close();
        } finally {
            executor.shutdown();
            MemoryMap m = map;
            if (m != null) {
                // Waits for a running synchronization (engineio serializes update() and close()).
                m.close();
            }
            fireConnectionStateChanged(ConnectionStateChangeType.DISCONNECTED, "factory-io-shm");
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Identity and handlers
    // ---------------------------------------------------------------------------------------------

    @Override
    public String getProtocolCode() {
        return "factory-io-shm";
    }

    @Override
    public String getProtocolName() {
        return "Factory I/O (shared memory)";
    }

    @Override
    public String getTransportCode() {
        return "shm";
    }

    @Override
    public String getTransportName() {
        return "Engine I/O shared memory";
    }

    @Override
    protected PlcTagHandler getTagHandler() {
        return tagHandler;
    }

    @Override
    protected PlcValueHandler getValueHandler() {
        return valueHandler;
    }

    @Override
    protected long getDefaultPollingInterval() {
        return Math.max(1, configuration.getPollingIntervalMs());
    }

    // ---------------------------------------------------------------------------------------------
    // Synchronization and catalogue
    // ---------------------------------------------------------------------------------------------

    /** One {@code update()}, then the tag list from the names. */
    private void sync(MemoryMap m) {
        m.update();
        List<TagInfo> tags = new ArrayList<>();
        for (MemoryGroup group : new MemoryGroup[] {MemoryGroup.INPUT, MemoryGroup.OUTPUT}) {
            Direction direction = group == MemoryGroup.INPUT ? Direction.INPUT : Direction.OUTPUT;
            for (DataType type : new DataType[] {DataType.BIT, DataType.INT, DataType.FLOAT}) {
                for (MemoryPoint point : m.points(group, type)) {
                    if (point.hasName()) {
                        TagType tagType = tagType(type);
                        // No ids in shared memory: the canonical address serves as id.
                        String id = direction + "/" + tagType + "/" + point.address();
                        tags.add(TagInfo.of(direction, tagType, point.address(), point.name(), id));
                    }
                }
            }
        }
        catalogue = new Catalogue(tags);
    }

    private static TagType tagType(DataType type) {
        return switch (type) {
            case BIT -> TagType.BIT;
            case INT -> TagType.INT;
            case FLOAT -> TagType.FLOAT;
            default -> throw new IllegalArgumentException(type.toString());
        };
    }

    private static MemoryGroup group(Direction direction) {
        return direction == Direction.INPUT ? MemoryGroup.INPUT : MemoryGroup.OUTPUT;
    }

    private static PlcResponseCode codeFor(RuntimeException e) {
        if (e instanceof MemoryMapTimeoutException) {
            return PlcResponseCode.REMOTE_BUSY;
        }
        if (e instanceof MemoryMapException || e instanceof IllegalStateException) {
            return PlcResponseCode.REMOTE_ERROR;
        }
        return PlcResponseCode.INTERNAL_ERROR;
    }

    private static void logFailure(String what, RuntimeException e) {
        if (e instanceof MemoryMapException || e instanceof IllegalStateException) {
            LOGGER.debug("factory-io-shm: {} failed: {}", what, e.getMessage());
        } else {
            LOGGER.error("factory-io-shm: {} failed unexpectedly", what, e);
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Request execution
    // ---------------------------------------------------------------------------------------------

    private <T> CompletableFuture<T> submit(Supplier<T> work, Supplier<T> whenClosed) {
        return executeThrottled(() -> {
            if (closed) {
                return CompletableFuture.completedFuture(whenClosed.get());
            }
            try {
                return CompletableFuture.supplyAsync(() -> closed ? whenClosed.get() : work.get(), executor);
            } catch (RejectedExecutionException e) {
                return CompletableFuture.completedFuture(whenClosed.get());
            }
        });
    }

    private <T> CompletableFuture<T> closedFailure() {
        return CompletableFuture.failedFuture(new PlcRuntimeException("factory-io-shm connection is closed"));
    }

    @Override
    protected CompletableFuture<PlcReadResponse> onRead(PlcReadRequest request) {
        if (closed) {
            return closedFailure();
        }
        return submit(() -> doRead(request), () -> new DefaultPlcReadResponse(request,
            Requests.readItems(request.getTagNames(), PlcResponseCode.REMOTE_ERROR)));
    }

    private PlcReadResponse doRead(PlcReadRequest request) {
        MemoryMap m = map;
        try {
            sync(m);
        } catch (RuntimeException e) {
            logFailure("read", e);
            Map<String, PlcResponseItem<PlcValue>> failed = Requests.readItems(request.getTagNames(), codeFor(e));
            record(request, failed);
            return new DefaultPlcReadResponse(request, failed);
        }
        Catalogue cat = catalogue;
        Map<String, PlcResponseItem<PlcValue>> items = new LinkedHashMap<>();
        for (String name : request.getTagNames()) {
            Catalogue.Resolution resolution = Requests.resolve(request.getTagResponseCode(name), request.getTag(name), cat);
            if (resolution.code() != PlcResponseCode.OK) {
                LOGGER.debug("factory-io-shm: {}: {}", name, resolution.message());
                items.put(name, new DefaultPlcResponseItem<>(resolution.code(), null));
                continue;
            }
            TagInfo info = resolution.tag();
            items.put(name, new DefaultPlcResponseItem<>(PlcResponseCode.OK,
                TagValues.toPlcValue(info.type(), value(m, info))));
        }
        record(request, items);
        return new DefaultPlcReadResponse(request, items);
    }

    private void record(PlcReadRequest request, Map<String, PlcResponseItem<PlcValue>> items) {
        for (Map.Entry<String, PlcResponseItem<PlcValue>> item : items.entrySet()) {
            PlcTag tag = request.getTag(item.getKey());
            transitions.record(tag == null ? item.getKey() : tag.getAddressString(), item.getValue().getResponseCode());
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Subscriptions (polling by PollingSubscriptionConnectionBase)
    // ---------------------------------------------------------------------------------------------

    @Override
    protected CompletableFuture<PlcSubscriptionResponse> onSubscribe(PlcSubscriptionRequest request) {
        if (closed) {
            return closedFailure();
        }
        return super.onSubscribe(IsolatingConsumers.isolate(request, this));
    }

    @Override
    protected PlcConsumerRegistration onRegisterConsumer(Consumer<PlcSubscriptionEvent> consumer,
                                                         Collection<PlcSubscriptionHandle> handles) {
        return super.onRegisterConsumer(IsolatingConsumers.wrap(consumer), handles);
    }

    private static Object value(MemoryMap m, TagInfo info) {
        MemoryGroup group = group(info.direction());
        return switch (info.type()) {
            case BIT -> m.bit(group, info.address()).get();
            case INT -> m.intValue(group, info.address()).get();
            case FLOAT -> m.floatValue(group, info.address()).get();
        };
    }

    @Override
    protected CompletableFuture<PlcWriteResponse> onWrite(PlcWriteRequest request) {
        if (closed) {
            return closedFailure();
        }
        return submit(() -> doWrite(request), () -> new DefaultPlcWriteResponse(request,
            Requests.writeCodes(request.getTagNames(), PlcResponseCode.REMOTE_ERROR)));
    }

    private PlcWriteResponse doWrite(PlcWriteRequest request) {
        MemoryMap m = map;
        // Synchronize first: engineio ignores a set() equal to its cached value, so a value another
        // program wrote since the last synchronization would otherwise hide this write.
        try {
            sync(m);
        } catch (RuntimeException e) {
            logFailure("write", e);
            return new DefaultPlcWriteResponse(request, Requests.writeCodes(request.getTagNames(), codeFor(e)));
        }
        Catalogue cat = catalogue;
        Map<String, PlcResponseCode> codes = new LinkedHashMap<>();
        List<String> written = new ArrayList<>();
        for (String name : request.getTagNames()) {
            Catalogue.Resolution resolution = Requests.resolve(request.getTagResponseCode(name), request.getTag(name), cat);
            if (resolution.code() != PlcResponseCode.OK) {
                LOGGER.debug("factory-io-shm: {}: {}", name, resolution.message());
                codes.put(name, resolution.code());
                continue;
            }
            TagInfo info = resolution.tag();
            if (((FactoryIoTag) request.getTag(name)).getMode() != Mode.NORMAL) {
                codes.put(name, PlcResponseCode.UNSUPPORTED);
                continue;
            }
            if (info.direction() == Direction.INPUT) {
                codes.put(name, PlcResponseCode.ACCESS_DENIED);
                continue;
            }
            TagValues.Conversion conversion = TagValues.forWrite(info.type(), request.getPlcValue(name));
            if (!conversion.ok()) {
                LOGGER.debug("factory-io-shm: {} ({}): {}", name, info.canonicalAddress(), conversion.message());
                codes.put(name, conversion.code());
                continue;
            }
            try {
                set(m, info, conversion.value());
            } catch (RuntimeException e) {
                logFailure("write", e);
                codes.put(name, codeFor(e));
                continue;
            }
            written.add(name);
        }
        if (!written.isEmpty()) {
            PlcResponseCode code = PlcResponseCode.OK;
            try {
                sync(m);
            } catch (RuntimeException e) {
                logFailure("write", e);
                code = codeFor(e);
            }
            for (String name : written) {
                codes.put(name, code);
            }
        }
        Map<String, PlcResponseCode> ordered = new LinkedHashMap<>();
        for (String name : request.getTagNames()) {
            ordered.put(name, codes.get(name));
        }
        return new DefaultPlcWriteResponse(request, ordered);
    }

    private static void set(MemoryMap m, TagInfo info, Object value) {
        MemoryGroup group = group(info.direction());
        switch (info.type()) {
            case BIT -> {
                MemoryBit bit = m.bit(group, info.address());
                bit.set((Boolean) value);
            }
            case INT -> {
                MemoryInt integer = m.intValue(group, info.address());
                integer.set((Integer) value);
            }
            case FLOAT -> {
                MemoryFloat real = m.floatValue(group, info.address());
                real.set((Float) value);
            }
        }
    }

    /** Synchronizes (so scene changes are seen) and answers the queries from the named points. */
    @Override
    protected CompletableFuture<PlcBrowseResponse> onBrowse(PlcBrowseRequest request) {
        return onBrowseWithInterceptor(request, null);
    }

    @Override
    protected CompletableFuture<PlcBrowseResponse> onBrowseWithInterceptor(PlcBrowseRequest request,
                                                                           PlcBrowseRequestInterceptor interceptor) {
        if (closed) {
            return closedFailure();
        }
        return submit(() -> {
            try {
                sync(map);
            } catch (RuntimeException e) {
                logFailure("browse", e);
                return Requests.browseFailed(request, codeFor(e));
            }
            return Requests.browse(request, interceptor, catalogue);
        }, () -> Requests.browseFailed(request, PlcResponseCode.REMOTE_ERROR));
    }

    /** Succeeds while the shared memory is open. */
    @Override
    protected CompletableFuture<PlcPingResponse> onPing(PlcPingRequest request) {
        MemoryMap m = map;
        if (closed || m == null || !m.isOpen()) {
            return closedFailure();
        }
        return CompletableFuture.completedFuture(new DefaultPlcPingResponse(request, PlcResponseCode.OK));
    }
}
