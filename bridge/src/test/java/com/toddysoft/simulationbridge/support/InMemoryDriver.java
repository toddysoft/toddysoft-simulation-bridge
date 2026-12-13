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

package com.toddysoft.simulationbridge.support;

import org.apache.plc4x.java.api.PlcConnection;
import org.apache.plc4x.java.api.authentication.PlcAuthentication;
import org.apache.plc4x.java.api.exceptions.PlcConnectionException;
import org.apache.plc4x.java.api.exceptions.PlcInvalidTagException;
import org.apache.plc4x.java.api.exceptions.PlcRuntimeException;
import org.apache.plc4x.java.api.messages.PlcBrowseItem;
import org.apache.plc4x.java.api.messages.PlcBrowseRequest;
import org.apache.plc4x.java.api.messages.PlcBrowseRequestInterceptor;
import org.apache.plc4x.java.api.messages.PlcBrowseResponse;
import org.apache.plc4x.java.api.messages.PlcPingRequest;
import org.apache.plc4x.java.api.messages.PlcPingResponse;
import org.apache.plc4x.java.api.messages.PlcReadRequest;
import org.apache.plc4x.java.api.messages.PlcReadResponse;
import org.apache.plc4x.java.api.messages.PlcWriteRequest;
import org.apache.plc4x.java.api.messages.PlcWriteResponse;
import org.apache.plc4x.java.api.metadata.PlcConnectionMetadata;
import org.apache.plc4x.java.api.model.PlcQuery;
import org.apache.plc4x.java.api.model.PlcTag;
import org.apache.plc4x.java.api.types.PlcResponseCode;
import org.apache.plc4x.java.api.types.PlcSubscriptionType;
import org.apache.plc4x.java.api.types.PlcValueType;
import org.apache.plc4x.java.api.value.PlcValue;
import org.apache.plc4x.java.spi.config.Configuration;
import org.apache.plc4x.java.spi.drivers.ConnectionBase;
import org.apache.plc4x.java.spi.drivers.DriverBase;
import org.apache.plc4x.java.spi.drivers.messages.DefaultPlcBrowseItem;
import org.apache.plc4x.java.spi.drivers.model.DefaultArrayInfo;
import org.apache.plc4x.java.spi.drivers.messages.DefaultPlcBrowseResponse;
import org.apache.plc4x.java.spi.drivers.messages.DefaultPlcPingResponse;
import org.apache.plc4x.java.spi.drivers.messages.DefaultPlcReadResponse;
import org.apache.plc4x.java.spi.drivers.messages.DefaultPlcWriteResponse;
import org.apache.plc4x.java.spi.drivers.messages.items.DefaultPlcResponseItem;
import org.apache.plc4x.java.spi.drivers.messages.items.PlcResponseItem;
import org.apache.plc4x.java.spi.drivers.tags.PlcTagHandler;
import org.apache.plc4x.java.spi.transports.api.TransportInstance;
import org.apache.plc4x.java.spi.values.DefaultPlcValueHandler;
import org.apache.plc4x.java.spi.values.PlcList;
import org.apache.plc4x.java.spi.values.PlcValueHandler;
import org.apache.plc4x.java.utils.auditlog.api.AuditLog;
import org.apache.plc4x.java.utils.subscriptionemulation.PollingSubscriptionConnectionBase;

import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A PLC4X driver for tests, protocol code {@code memory}: devices live in this JVM.
 *
 * <p>Connection string {@code memory://<device>?browse=true&subscribe=true&poll-ms=5} ({@code echo-error=true}:
 * connecting fails with the connection string in the message). Tag addresses
 * are {@code <name>:<TYPE>}, e.g. {@code level:REAL}; any address exists (value 0/false/"") unless
 * the device marks it missing. Tests control and inspect a device through {@link #device(String)}:
 * values, read-only tags, refused writes, delays, failures, counters and write times.
 */
public class InMemoryDriver extends DriverBase {

    private static final Map<String, Device> DEVICES = new ConcurrentHashMap<>();

    /** The device with that name (created on first use). */
    public static Device device(String name) {
        return DEVICES.computeIfAbsent(name, Device::new);
    }

    /** Forgets all devices. */
    public static void reset() {
        DEVICES.clear();
    }

    /** State and switches of one simulated PLC. */
    public static final class Device {
        public final String name;
        final Map<String, PlcValue> values = new ConcurrentHashMap<>();
        final Map<String, PlcValueType> types = new ConcurrentHashMap<>();
        final Map<String, Long> writtenAt = new ConcurrentHashMap<>();
        /** Array tags: name → number of elements (browsed with bounds 0 … size - 1, no element items). */
        final Map<String, Integer> arrays = new ConcurrentHashMap<>();
        public final Set<String> readOnly = ConcurrentHashMap.newKeySet();
        public final Set<String> refuseWrites = ConcurrentHashMap.newKeySet();
        public final Set<String> missing = ConcurrentHashMap.newKeySet();
        public volatile boolean down;
        /** Opening a connection throws {@link NoClassDefFoundError}, like a driver missing a library. */
        public volatile boolean linkageError;
        public final AtomicInteger openAttempts = new AtomicInteger();
        public volatile int delayMs;
        public final AtomicInteger reads = new AtomicInteger();
        public final AtomicInteger writes = new AtomicInteger();
        public final AtomicInteger writeRequests = new AtomicInteger();
        public final AtomicInteger connects = new AtomicInteger();
        /** Connections opened up to this count stay connected but answer every read and write with REMOTE_ERROR. */
        volatile int wedgedUpTo;

        Device(String name) {
            this.name = name;
        }

        /** The connections open now break without noticing it: still connected, every request answered with an error; new ones work. */
        public void wedgeOpenConnections() {
            wedgedUpTo = connects.get();
        }

        /** Declares a tag (for browsing). */
        public Device define(String tagName, PlcValueType type) {
            types.put(tagName, type);
            values.putIfAbsent(tagName, zero(new MemoryTag(tagName, type)));
            return this;
        }

        /** Declares an array tag of that element type (for browsing); its value is a list of zeros. */
        public Device defineArray(String tagName, PlcValueType type, int size) {
            types.put(tagName, type);
            arrays.put(tagName, size);
            MemoryTag tag = new MemoryTag(tagName, type);
            values.put(tagName, new PlcList(java.util.Collections.nCopies(size, zero(tag))));
            return this;
        }

        /** Sets an array's elements as the PLC program would. */
        public void setArray(String tagName, Object... elements) {
            MemoryTag tag = new MemoryTag(tagName, types.get(tagName));
            List<PlcValue> list = new ArrayList<>();
            for (Object element : elements) {
                list.add(DefaultPlcValueHandler.of(tag, element));
            }
            values.put(tagName, new PlcList(list));
        }

        /** Sets a value as the PLC program would. */
        public void set(String tagName, Object value) {
            PlcValueType type = types.getOrDefault(tagName, PlcValueType.NULL);
            values.put(tagName, value instanceof PlcValue v ? v : DefaultPlcValueHandler.of(new MemoryTag(tagName, type), value));
        }

        /** The current value, or {@code null}. */
        public PlcValue get(String tagName) {
            return values.get(tagName);
        }

        public Object object(String tagName) {
            PlcValue value = values.get(tagName);
            return value == null ? null : value.getObject();
        }

        /** {@code System.nanoTime()} of the last write of the tag, or 0. */
        public long writtenAt(String tagName) {
            return writtenAt.getOrDefault(tagName, 0L);
        }
    }

    // -------------------------------------------------------------------------------------------
    // Tags
    // -------------------------------------------------------------------------------------------

    /** {@code <name>:<TYPE>}. */
    public record MemoryTag(String tagName, PlcValueType type) implements PlcTag {
        static final Pattern PATTERN = Pattern.compile("^(?<name>[A-Za-z0-9_. -]+):(?<type>[A-Z_]+)$");

        static MemoryTag of(String address) {
            Matcher m = PATTERN.matcher(address == null ? "" : address);
            if (!m.matches()) {
                throw new PlcInvalidTagException(address);
            }
            try {
                return new MemoryTag(m.group("name"), PlcValueType.valueOf(m.group("type")));
            } catch (IllegalArgumentException e) {
                throw new PlcInvalidTagException(address);
            }
        }

        @Override
        public String getAddressString() {
            return tagName + ":" + type.name();
        }

        @Override
        public PlcValueType getPlcValueType() {
            return type;
        }
    }

    record AllQuery(String text) implements PlcQuery {
        @Override
        public String getQueryString() {
            return text;
        }
    }

    static final class Handler implements PlcTagHandler {
        @Override
        public PlcTag parseTag(String tagAddress) {
            return MemoryTag.of(tagAddress);
        }

        @Override
        public PlcQuery parseQuery(String query) {
            return new AllQuery(query);
        }
    }

    static PlcValue zero(MemoryTag tag) {
        Object zero = switch (tag.type()) {
            case BOOL -> Boolean.FALSE;
            case STRING, WSTRING, CHAR, WCHAR -> "";
            default -> 0;
        };
        return DefaultPlcValueHandler.of(tag, zero);
    }

    // -------------------------------------------------------------------------------------------
    // Driver
    // -------------------------------------------------------------------------------------------

    public static final class MemoryConfiguration implements Configuration {
    }

    @Override
    public String getProtocolCode() {
        return "memory";
    }

    @Override
    public String getProtocolName() {
        return "In-memory test PLC";
    }

    @Override
    protected Class<? extends Configuration> getConfigurationClass() {
        return MemoryConfiguration.class;
    }

    @Override
    public PlcConnection getConnection(String connectionString) throws PlcConnectionException {
        return getConnection(connectionString, null);
    }

    @Override
    public PlcConnection getConnection(String connectionString, PlcAuthentication authentication)
        throws PlcConnectionException {
        URI uri = URI.create(connectionString);
        if (!"memory".equals(uri.getScheme()) || uri.getHost() == null) {
            throw new PlcConnectionException("expected memory://<device>");
        }
        Map<String, String> params = new LinkedHashMap<>();
        if (uri.getQuery() != null) {
            for (String pair : uri.getQuery().split("&")) {
                String[] kv = pair.split("=", 2);
                params.put(kv[0], kv.length > 1 ? kv[1] : "");
            }
        }
        Device target = device(uri.getHost());
        target.openAttempts.incrementAndGet();
        if (target.linkageError) {
            throw new NoClassDefFoundError("com/example/MissingLibraryClass");
        }
        if ("true".equals(params.get("echo-error"))) {
            // Like drivers that put the whole connection string, secrets included, into their errors.
            throw new PlcConnectionException("cannot connect to " + connectionString);
        }
        return new MemoryConnection(device(uri.getHost()), !"false".equals(params.get("browse")),
            !"false".equals(params.get("subscribe")), Long.parseLong(params.getOrDefault("poll-ms", "5")));
    }

    @Override
    protected ConnectionBase<?> getConnection(Configuration configuration, TransportInstance<?> transportInstance,
                                              AuditLog auditLog) {
        throw new UnsupportedOperationException();
    }

    // -------------------------------------------------------------------------------------------
    // Connection
    // -------------------------------------------------------------------------------------------

    static final class MemoryConnection extends PollingSubscriptionConnectionBase<MemoryConfiguration> {
        private final Device device;
        private final boolean browse;
        private final boolean subscribe;
        private final long pollMs;
        private final ExecutorService executor = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "memory-plc");
            t.setDaemon(true);
            return t;
        });
        private volatile boolean connected;
        private volatile int generation;

        MemoryConnection(Device device, boolean browse, boolean subscribe, long pollMs) {
            super(new MemoryConfiguration(), null, AuditLog.builder().withSource("memory").build());
            this.device = device;
            this.browse = browse;
            this.subscribe = subscribe;
            this.pollMs = pollMs;
        }

        @Override
        protected void onConnect() throws PlcConnectionException {
            generation = device.connects.incrementAndGet();
            if (device.down) {
                throw new PlcConnectionException("memory://" + device.name + ": connection refused (test)");
            }
            connected = true;
        }

        private boolean wedged() {
            return generation <= device.wedgedUpTo;
        }

        @Override
        public boolean isConnected() {
            return connected && !device.down;
        }

        @Override
        public void close() throws Exception {
            connected = false;
            super.close();
            executor.shutdownNow();
        }

        @Override
        public String getProtocolCode() {
            return "memory";
        }

        @Override
        public PlcConnectionMetadata getMetadata() {
            return new PlcConnectionMetadata() {
                @Override
                public boolean isReadSupported() {
                    return true;
                }

                @Override
                public boolean isWriteSupported() {
                    return true;
                }

                @Override
                public boolean isSubscribeSupported() {
                    return subscribe;
                }

                @Override
                public boolean isBrowseSupported() {
                    return browse;
                }
            };
        }

        @Override
        protected PlcTagHandler getTagHandler() {
            return new Handler();
        }

        @Override
        protected PlcValueHandler getValueHandler() {
            return new DefaultPlcValueHandler();
        }

        @Override
        protected long getDefaultPollingInterval() {
            return pollMs;
        }

        private <T> CompletableFuture<T> async(java.util.function.Supplier<T> work) {
            return executeThrottled(() -> CompletableFuture.supplyAsync(() -> {
                if (device.delayMs > 0) {
                    try {
                        Thread.sleep(device.delayMs);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                return work.get();
            }, executor));
        }

        @Override
        protected CompletableFuture<PlcReadResponse> onRead(PlcReadRequest request) {
            if (!connected) {
                return CompletableFuture.failedFuture(new PlcRuntimeException("closed"));
            }
            return async(() -> {
                Map<String, PlcResponseItem<PlcValue>> items = new LinkedHashMap<>();
                for (String name : request.getTagNames()) {
                    if (request.getTagResponseCode(name) != PlcResponseCode.OK) {
                        items.put(name, new DefaultPlcResponseItem<>(request.getTagResponseCode(name), null));
                        continue;
                    }
                    MemoryTag tag = (MemoryTag) request.getTag(name);
                    device.reads.incrementAndGet();
                    if (device.down || wedged()) {
                        items.put(name, new DefaultPlcResponseItem<>(PlcResponseCode.REMOTE_ERROR, null));
                    } else if (device.missing.contains(tag.tagName())) {
                        items.put(name, new DefaultPlcResponseItem<>(PlcResponseCode.NOT_FOUND, null));
                    } else {
                        device.types.putIfAbsent(tag.tagName(), tag.type());
                        PlcValue value = device.values.computeIfAbsent(tag.tagName(), n -> zero(tag));
                        items.put(name, new DefaultPlcResponseItem<>(PlcResponseCode.OK, value));
                    }
                }
                return new DefaultPlcReadResponse(request, items);
            });
        }

        @Override
        protected CompletableFuture<PlcWriteResponse> onWrite(PlcWriteRequest request) {
            if (!connected) {
                return CompletableFuture.failedFuture(new PlcRuntimeException("closed"));
            }
            return async(() -> {
                device.writeRequests.incrementAndGet();
                Map<String, PlcResponseCode> codes = new LinkedHashMap<>();
                for (String name : request.getTagNames()) {
                    if (request.getTagResponseCode(name) != PlcResponseCode.OK) {
                        codes.put(name, request.getTagResponseCode(name));
                        continue;
                    }
                    MemoryTag tag = (MemoryTag) request.getTag(name);
                    if (device.down || wedged()) {
                        codes.put(name, PlcResponseCode.REMOTE_ERROR);
                    } else if (device.missing.contains(tag.tagName())) {
                        codes.put(name, PlcResponseCode.NOT_FOUND);
                    } else if (device.readOnly.contains(tag.tagName()) || device.refuseWrites.contains(tag.tagName())) {
                        codes.put(name, PlcResponseCode.ACCESS_DENIED);
                    } else {
                        device.types.putIfAbsent(tag.tagName(), tag.type());
                        device.values.put(tag.tagName(), request.getPlcValue(name));
                        device.writtenAt.put(tag.tagName(), System.nanoTime());
                        device.writes.incrementAndGet();
                        codes.put(name, PlcResponseCode.OK);
                    }
                }
                return new DefaultPlcWriteResponse(request, codes);
            });
        }

        @Override
        protected CompletableFuture<PlcBrowseResponse> onBrowse(PlcBrowseRequest request) {
            return onBrowseWithInterceptor(request, null);
        }

        @Override
        protected CompletableFuture<PlcBrowseResponse> onBrowseWithInterceptor(PlcBrowseRequest request,
                                                                               PlcBrowseRequestInterceptor interceptor) {
            if (!browse) {
                return CompletableFuture.failedFuture(new PlcRuntimeException("Browse not supported"));
            }
            return async(() -> {
                Map<String, PlcResponseCode> codes = new LinkedHashMap<>();
                Map<String, List<PlcBrowseItem>> values = new LinkedHashMap<>();
                for (String query : request.getQueryNames()) {
                    // A name with a dot ("Motor.speed") is browsed as a container without a tag ("Motor"),
                    // whose child ("speed") has the tag, as drivers such as S7 report a data block's members.
                    List<PlcBrowseItem> items = new ArrayList<>();
                    Map<String, Map<String, PlcBrowseItem>> containers = new java.util.TreeMap<>();
                    device.types.forEach((name, type) -> {
                        if (!device.missing.contains(name)) {
                            int dot = name.indexOf('.');
                            Integer size = device.arrays.get(name);
                            PlcBrowseItem item = new DefaultPlcBrowseItem(new MemoryTag(name, type),
                                dot < 0 ? name : name.substring(dot + 1), true, !device.readOnly.contains(name),
                                Set.of(PlcSubscriptionType.CHANGE_OF_STATE, PlcSubscriptionType.CYCLIC), size != null,
                                size == null ? List.of() : List.of(new DefaultArrayInfo(0, size - 1)), Map.of(),
                                Map.of());
                            if (dot < 0) {
                                items.add(item);
                            } else {
                                containers.computeIfAbsent(name.substring(0, dot), k -> new java.util.TreeMap<>())
                                    .put(item.getName(), item);
                            }
                        }
                    });
                    containers.forEach((name, children) -> items.add(new DefaultPlcBrowseItem(null, name, false,
                        false, Set.of(), false, List.of(), children, Map.of())));
                    items.sort((a, b) -> a.getName().compareTo(b.getName()));
                    codes.put(query, PlcResponseCode.OK);
                    values.put(query, items);
                }
                return new DefaultPlcBrowseResponse(request, codes, values);
            });
        }

        @Override
        protected CompletableFuture<PlcPingResponse> onPing(PlcPingRequest request) {
            return device.down ? CompletableFuture.failedFuture(new PlcRuntimeException("down"))
                : CompletableFuture.completedFuture(new DefaultPlcPingResponse(request, PlcResponseCode.OK));
        }
    }
}
