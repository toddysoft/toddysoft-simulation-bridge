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

package com.toddysoft.simulationbridge.factoryio.driver.web.connection;

import com.fasterxml.jackson.databind.JsonNode;
import com.toddysoft.simulationbridge.factoryio.driver.web.catalogue.Catalogue;
import com.toddysoft.simulationbridge.factoryio.driver.web.catalogue.TagInfo;
import com.toddysoft.simulationbridge.factoryio.driver.web.client.WebApiClient;
import com.toddysoft.simulationbridge.factoryio.driver.web.client.WebApiError;
import com.toddysoft.simulationbridge.factoryio.driver.web.client.WebApiException;
import com.toddysoft.simulationbridge.factoryio.driver.web.client.WebApiTag;
import com.toddysoft.simulationbridge.factoryio.driver.web.client.WebApiValue;
import com.toddysoft.simulationbridge.factoryio.driver.web.config.FactoryIoWebConfiguration;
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
import org.apache.plc4x.java.api.messages.PlcSubscriptionEvent;
import org.apache.plc4x.java.api.messages.PlcSubscriptionRequest;
import org.apache.plc4x.java.api.messages.PlcSubscriptionResponse;
import org.apache.plc4x.java.api.model.PlcConsumerRegistration;
import org.apache.plc4x.java.api.model.PlcSubscriptionHandle;
import org.apache.plc4x.java.api.messages.PlcReadResponse;
import org.apache.plc4x.java.api.messages.PlcWriteRequest;
import org.apache.plc4x.java.api.messages.PlcWriteResponse;
import org.apache.plc4x.java.api.model.PlcTag;
import org.apache.plc4x.java.api.types.PlcResponseCode;
import org.apache.plc4x.java.api.value.PlcValue;
import org.apache.plc4x.java.spi.drivers.messages.DefaultPlcPingResponse;
import org.apache.plc4x.java.spi.drivers.messages.DefaultPlcReadResponse;
import org.apache.plc4x.java.spi.drivers.messages.DefaultPlcWriteResponse;
import org.apache.plc4x.java.spi.drivers.messages.items.DefaultPlcResponseItem;
import org.apache.plc4x.java.spi.drivers.messages.items.PlcResponseItem;
import org.apache.plc4x.java.spi.drivers.tags.PlcTagHandler;
import org.apache.plc4x.java.spi.values.PlcValueHandler;
import org.apache.plc4x.java.api.types.ConnectionStateChangeType;
import org.apache.plc4x.java.utils.auditlog.api.AuditLog;
import org.apache.plc4x.java.utils.subscriptionemulation.PollingSubscriptionConnectionBase;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * A PLC4X connection to Factory I/O's Web API.
 *
 * <p><b>Requests.</b> A read is one {@code GET /api/tag/values} for the resolved tags; a write is one
 * {@code PUT} per write mode used ({@code /api/tag/values}, {@code -force}, {@code -release},
 * {@code -alwayson}, {@code -alwaysoff}). Inputs can be forced and given faults but not set;
 * {@code always-on} and {@code always-off} apply to bits only and take a boolean that switches the
 * fault on or off; {@code release} releases a force (not a fault) and ignores the written value. Every tag of a request gets a definite response code (see the
 * README); only connecting fails with an exception. Inputs are refused locally with
 * {@code ACCESS_DENIED}; values are checked locally ({@code INVALID_DATATYPE}, {@code OUT_OF_RANGE}).
 *
 * <p><b>Catalogue.</b> The tag list is read at connect, re-read before a request when older than
 * {@code catalogue-refresh-ms}, and re-read at once when Factory I/O does not know an id any more (it
 * was restarted or the scene changed); the request is then retried once with the new ids.
 *
 * <p><b>Threading.</b> All methods are safe from any thread. Requests run one at a time (PLC4X's
 * request throttle) on a platform thread owned by the connection; subscriptions are polled by PLC4X's
 * {@link PollingSubscriptionConnectionBase} through the same path. {@link #close()} stops polling,
 * completes a running or queued request with {@code REMOTE_ERROR} for each tag, and makes later
 * requests fail.
 */
public class FactoryIoWebConnection extends PollingSubscriptionConnectionBase<FactoryIoWebConfiguration> {

    private static final Logger LOGGER = LoggerFactory.getLogger(FactoryIoWebConnection.class);
    private static final AtomicInteger THREADS = new AtomicInteger();

    private final URI baseUri;
    private final boolean insecureRemote;
    private final PlcTagHandler tagHandler = new FactoryIoTagHandler();
    private final PlcValueHandler valueHandler = new FactoryIoValueHandler();
    private final ExecutorService executor;
    private final ResultTransitions transitions = new ResultTransitions("factory-io-web", LOGGER);

    private volatile WebApiClient client;
    private volatile Catalogue catalogue = Catalogue.empty();
    private volatile long catalogueNanos;
    private volatile boolean connected;
    private volatile boolean closed;

    /**
     * @param baseUri        {@code http://host:port} or {@code https://host:port}
     * @param insecureRemote plain HTTP to a non-loopback host permitted by {@code allow-insecure}; warned
     *                       about on every connect
     */
    public FactoryIoWebConnection(FactoryIoWebConfiguration configuration, URI baseUri, boolean insecureRemote,
                                  AuditLog auditLog) {
        super(configuration, null, auditLog);
        this.baseUri = baseUri;
        this.insecureRemote = insecureRemote;
        this.executor = Executors.newCachedThreadPool(runnable -> {
            Thread thread = new Thread(runnable, "factory-io-web-" + baseUri.getAuthority() + "-"
                + THREADS.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
    }

    /** {@code http://host:port} or {@code https://host:port}. */
    public URI getBaseUri() {
        return baseUri;
    }

    /** The HTTP client while connected (tests). */
    WebApiClient client() {
        return client;
    }

    /** The catalogue as last read (never {@code null}). */
    public Catalogue getCatalogue() {
        return catalogue;
    }

    private boolean https() {
        return "https".equals(baseUri.getScheme());
    }

    // ---------------------------------------------------------------------------------------------
    // Lifecycle
    // ---------------------------------------------------------------------------------------------

    @Override
    protected void onConnect() throws PlcConnectionException {
        if (closed) {
            throw new PlcConnectionException("factory-io-web connection to " + baseUri + " is closed");
        }
        if (connected) {
            return;
        }
        if (insecureRemote) {
            LOGGER.warn("factory-io-web: plain HTTP to {} (allow-insecure=true): requests are unencrypted and "
                + "Factory I/O's Web API has no authentication, so anyone on the network can read and change "
                + "the scene", baseUri.getHost());
        }
        if (https() && !configuration.isTlsVerify()) {
            LOGGER.warn("factory-io-web: tls.verify=false: the certificate and host name of {} are not verified",
                baseUri.getAuthority());
        }
        WebApiClient newClient = null;
        try {
            newClient = WebApiClient.create(baseUri, configuration);
            List<WebApiTag> tags = newClient.tags();
            client = newClient;
            setCatalogue(tags);
        } catch (WebApiException e) {
            if (newClient != null) {
                newClient.close();
            }
            throw new PlcConnectionException("factory-io-web: cannot connect to " + baseUri + ": " + e.getMessage(), e);
        }
        connected = true;
        LOGGER.info("factory-io-web: {}, {} tags", baseUri, catalogue.size());
        fireConnectionStateChanged(ConnectionStateChangeType.CONNECTED, baseUri.toString());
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
            WebApiClient c = client;
            if (c != null) {
                c.close();
            }
            executor.shutdownNow();
            fireConnectionStateChanged(ConnectionStateChangeType.DISCONNECTED, baseUri.toString());
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Identity and handlers
    // ---------------------------------------------------------------------------------------------

    @Override
    public String getProtocolCode() {
        return "factory-io-web";
    }

    @Override
    public String getProtocolName() {
        return "Factory I/O (Web API)";
    }

    @Override
    public String getTransportCode() {
        return baseUri.getScheme();
    }

    @Override
    public String getTransportName() {
        return https() ? "HTTPS" : "HTTP";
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
    // Catalogue
    // ---------------------------------------------------------------------------------------------

    private void setCatalogue(List<WebApiTag> tags) {
        catalogue = new Catalogue(tags.stream().map(WebApiTag::toTagInfo).toList());
        catalogueNanos = System.nanoTime();
    }

    private Catalogue currentCatalogue() throws WebApiException {
        long refreshMs = configuration.getCatalogueRefreshMs();
        if (refreshMs > 0 && System.nanoTime() - catalogueNanos > refreshMs * 1_000_000L) {
            return reloadCatalogue();
        }
        return catalogue;
    }

    private Catalogue reloadCatalogue() throws WebApiException {
        setCatalogue(client.tags());
        return catalogue;
    }

    // ---------------------------------------------------------------------------------------------
    // Request execution
    // ---------------------------------------------------------------------------------------------

    /**
     * Runs blocking work on the connection's thread, one request at a time. If the connection is
     * closed by the time the request's turn comes, {@code whenClosed} answers it instead.
     */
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
        return CompletableFuture.failedFuture(
            new PlcRuntimeException("factory-io-web connection to " + baseUri + " is closed"));
    }

    private static PlcResponseCode codeFor(WebApiException e) {
        return e.kind() == WebApiException.Kind.TIMEOUT ? PlcResponseCode.REMOTE_BUSY : PlcResponseCode.REMOTE_ERROR;
    }

    // ---------------------------------------------------------------------------------------------
    // Read
    // ---------------------------------------------------------------------------------------------

    @Override
    protected CompletableFuture<PlcReadResponse> onRead(PlcReadRequest request) {
        if (closed) {
            return closedFailure();
        }
        return submit(() -> doRead(request),
            () -> new DefaultPlcReadResponse(request, Requests.readItems(request.getTagNames(), PlcResponseCode.REMOTE_ERROR)));
    }

    private PlcReadResponse doRead(PlcReadRequest request) {
        Map<String, PlcResponseItem<PlcValue>> items = new LinkedHashMap<>();
        try {
            Catalogue cat = currentCatalogue();
            Map<String, TagInfo> resolved = resolve(request.getTagNames(), request::getTagResponseCode,
                request::getTag, cat, items);
            if (!resolved.isEmpty()) {
                Map<String, JsonNode> values = client.values(ids(resolved));
                if (!values.keySet().containsAll(ids(resolved))) {
                    // Factory I/O does not know some ids any more: re-read the tag list and retry once.
                    items.clear();
                    resolved = resolve(request.getTagNames(), request::getTagResponseCode, request::getTag,
                        reloadCatalogue(), items);
                    values = resolved.isEmpty() ? Map.of() : client.values(ids(resolved));
                }
                for (Map.Entry<String, TagInfo> entry : resolved.entrySet()) {
                    items.put(entry.getKey(), value(entry.getValue(), values.get(entry.getValue().id())));
                }
            }
        } catch (WebApiException e) {
            LOGGER.debug("factory-io-web: read from {} failed: {}", baseUri, e.getMessage());
            PlcResponseCode code = codeFor(e);
            for (String name : request.getTagNames()) {
                items.putIfAbsent(name, new DefaultPlcResponseItem<>(code, null));
            }
        } catch (RuntimeException e) {
            LOGGER.error("factory-io-web: read from {} failed unexpectedly", baseUri, e);
            for (String name : request.getTagNames()) {
                items.putIfAbsent(name, new DefaultPlcResponseItem<>(PlcResponseCode.INTERNAL_ERROR, null));
            }
        }
        for (Map.Entry<String, PlcResponseItem<PlcValue>> item : items.entrySet()) {
            PlcTag tag = request.getTag(item.getKey());
            transitions.record(tag == null ? item.getKey() : tag.getAddressString(), item.getValue().getResponseCode());
        }
        return new DefaultPlcReadResponse(request, items);
    }

    private PlcResponseItem<PlcValue> value(TagInfo info, JsonNode node) {
        Object value = WebApiClient.fromJson(info.type(), node);
        if (value == null) {
            LOGGER.warn("factory-io-web: unexpected value {} for {} ({}) from {}", node, info.canonicalAddress(),
                info.name(), baseUri);
            return new DefaultPlcResponseItem<>(PlcResponseCode.REMOTE_ERROR, null);
        }
        return new DefaultPlcResponseItem<>(PlcResponseCode.OK, TagValues.toPlcValue(info.type(), value));
    }

    /**
     * Resolves the request's tags against the catalogue; tags that fail (builder error, unknown, ambiguous)
     * get their item in {@code failures}.
     */
    private static Map<String, TagInfo> resolve(Iterable<String> names,
                                                    java.util.function.Function<String, PlcResponseCode> requestCode,
                                                    java.util.function.Function<String, PlcTag> tags,
                                                    Catalogue cat, Map<String, PlcResponseItem<PlcValue>> failures) {
        Map<String, TagInfo> resolved = new LinkedHashMap<>();
        for (String name : names) {
            Catalogue.Resolution resolution = resolveOne(name, requestCode, tags, cat);
            if (resolution.code() == PlcResponseCode.OK) {
                resolved.put(name, resolution.tag());
            } else {
                failures.put(name, new DefaultPlcResponseItem<>(resolution.code(), null));
            }
        }
        return resolved;
    }

    private static Catalogue.Resolution resolveOne(String name,
                                                   java.util.function.Function<String, PlcResponseCode> requestCode,
                                                   java.util.function.Function<String, PlcTag> tags, Catalogue cat) {
        Catalogue.Resolution resolution = Requests.resolve(requestCode.apply(name), tags.apply(name), cat);
        if (resolution.code() != PlcResponseCode.OK) {
            LOGGER.debug("factory-io-web: {}: {}", name, resolution.message());
        }
        return resolution;
    }

    private static List<String> ids(Map<String, TagInfo> resolved) {
        return resolved.values().stream().map(TagInfo::id).distinct().toList();
    }

    // ---------------------------------------------------------------------------------------------
    // Write
    // ---------------------------------------------------------------------------------------------

    private record PendingWrite(String name, FactoryIoTag tag, TagInfo info, Object value) {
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
        Map<String, PlcResponseCode> codes = new LinkedHashMap<>();
        try {
            Catalogue cat = currentCatalogue();
            Map<Mode, List<PendingWrite>> batches = new EnumMap<>(Mode.class);
            for (String name : request.getTagNames()) {
                PendingWrite pending = prepare(name, request, cat, codes);
                if (pending != null) {
                    batches.computeIfAbsent(pending.tag().getMode(), m -> new ArrayList<>()).add(pending);
                }
            }
            for (Map.Entry<Mode, List<PendingWrite>> batch : batches.entrySet()) {
                writeBatch(batch.getKey(), batch.getValue(), request, codes);
            }
        } catch (WebApiException e) {
            LOGGER.debug("factory-io-web: write to {} failed: {}", baseUri, e.getMessage());
            PlcResponseCode code = codeFor(e);
            for (String name : request.getTagNames()) {
                codes.putIfAbsent(name, code);
            }
        } catch (RuntimeException e) {
            LOGGER.error("factory-io-web: write to {} failed unexpectedly", baseUri, e);
            for (String name : request.getTagNames()) {
                codes.putIfAbsent(name, PlcResponseCode.INTERNAL_ERROR);
            }
        }
        return new DefaultPlcWriteResponse(request, codes);
    }

    /** Resolves and checks one tag of a write; returns {@code null} with its code set if it is not sent. */
    private PendingWrite prepare(String name, PlcWriteRequest request, Catalogue cat, Map<String, PlcResponseCode> codes) {
        Catalogue.Resolution resolution = resolveOne(name, request::getTagResponseCode, request::getTag, cat);
        if (resolution.code() != PlcResponseCode.OK) {
            codes.put(name, resolution.code());
            return null;
        }
        FactoryIoTag tag = (FactoryIoTag) request.getTag(name);
        TagInfo info = resolution.tag();
        Mode mode = tag.getMode();
        if (mode == Mode.NORMAL && info.direction() == Direction.INPUT) {
            // Inputs can be forced and given faults, but not set.
            LOGGER.debug("factory-io-web: {} ({}) is an input and cannot be written", name, info.canonicalAddress());
            codes.put(name, PlcResponseCode.ACCESS_DENIED);
            return null;
        }
        if ((mode == Mode.ALWAYS_ON || mode == Mode.ALWAYS_OFF) && info.type() != TagType.BIT) {
            LOGGER.debug("factory-io-web: {} ({}): {} applies to bits only", name, info.canonicalAddress(), mode.keyword());
            codes.put(name, PlcResponseCode.INVALID_DATATYPE);
            return null;
        }
        if (mode.ignoresValue()) {
            // release: only the id is sent.
            return new PendingWrite(name, tag, info, null);
        }
        TagValues.Conversion conversion = TagValues.forWrite(info.type(), request.getPlcValue(name));
        if (!conversion.ok()) {
            LOGGER.debug("factory-io-web: {} ({}): {}", name, info.canonicalAddress(), conversion.message());
            codes.put(name, conversion.code());
            return null;
        }
        return new PendingWrite(name, tag, info, conversion.value());
    }

    private void writeBatch(Mode mode, List<PendingWrite> batch, PlcWriteRequest request,
                            Map<String, PlcResponseCode> codes) {
        List<PendingWrite> retry = new ArrayList<>();
        try {
            Map<String, WebApiError> errors = byId(client.write(mode, values(batch)));
            List<PendingWrite> unknown = new ArrayList<>();
            for (PendingWrite pending : batch) {
                WebApiError error = errors.get(pending.info().id());
                if (error == null) {
                    codes.put(pending.name(), PlcResponseCode.OK);
                } else if (error.code() == WebApiError.INPUT_NOT_WRITABLE) {
                    codes.put(pending.name(), PlcResponseCode.ACCESS_DENIED);
                } else {
                    unknown.add(pending);
                }
            }
            if (unknown.isEmpty()) {
                return;
            }
            // Either the id is gone (Factory I/O restarted, scene changed) or the server refused the item.
            Catalogue fresh = reloadCatalogue();
            for (PendingWrite pending : unknown) {
                Catalogue.Resolution again = fresh.resolve(pending.tag());
                WebApiError error = errors.get(pending.info().id());
                if (again.code() != PlcResponseCode.OK) {
                    codes.put(pending.name(), again.code());
                } else if (again.tag().id().equals(pending.info().id())) {
                    LOGGER.warn("factory-io-web: {} refused {} ({}): code {} {}", baseUri,
                        pending.info().canonicalAddress(), pending.info().name(), error.code(), error.error());
                    codes.put(pending.name(), PlcResponseCode.REMOTE_ERROR);
                } else if (again.tag().direction() == Direction.INPUT && mode == Mode.NORMAL) {
                    codes.put(pending.name(), PlcResponseCode.ACCESS_DENIED);
                } else {
                    retry.add(new PendingWrite(pending.name(), pending.tag(), again.tag(), pending.value()));
                }
            }
            if (retry.isEmpty()) {
                return;
            }
            Map<String, WebApiError> retryErrors = byId(client.write(mode, values(retry)));
            for (PendingWrite pending : retry) {
                WebApiError error = retryErrors.get(pending.info().id());
                if (error == null) {
                    codes.put(pending.name(), PlcResponseCode.OK);
                } else if (error.code() == WebApiError.INPUT_NOT_WRITABLE) {
                    codes.put(pending.name(), PlcResponseCode.ACCESS_DENIED);
                } else {
                    LOGGER.warn("factory-io-web: {} refused {} ({}): code {} {}", baseUri,
                        pending.info().canonicalAddress(), pending.info().name(), error.code(), error.error());
                    codes.put(pending.name(), PlcResponseCode.REMOTE_ERROR);
                }
            }
        } catch (WebApiException e) {
            LOGGER.debug("factory-io-web: write to {} failed: {}", baseUri, e.getMessage());
            PlcResponseCode code = codeFor(e);
            for (PendingWrite pending : batch) {
                codes.putIfAbsent(pending.name(), code);
            }
        }
    }

    private static List<WebApiValue> values(List<PendingWrite> batch) {
        return batch.stream().map(p -> new WebApiValue(p.info().id(), p.value())).toList();
    }

    private static Map<String, WebApiError> byId(List<WebApiError> errors) {
        Map<String, WebApiError> map = new LinkedHashMap<>();
        for (WebApiError error : errors) {
            map.putIfAbsent(error.id(), error);
        }
        return map;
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

    // ---------------------------------------------------------------------------------------------
    // Browse
    // ---------------------------------------------------------------------------------------------

    /** Re-reads the tag list (so scene changes are seen) and answers the queries from it. */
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
                return Requests.browse(request, interceptor, reloadCatalogue());
            } catch (WebApiException e) {
                LOGGER.debug("factory-io-web: browse of {} failed: {}", baseUri, e.getMessage());
                return Requests.browseFailed(request, codeFor(e));
            }
        }, () -> Requests.browseFailed(request, PlcResponseCode.REMOTE_ERROR));
    }

    // ---------------------------------------------------------------------------------------------
    // Ping
    // ---------------------------------------------------------------------------------------------

    /** Reads one tag's value (or the tag list if the scene is empty); fails naming the host. */
    @Override
    protected CompletableFuture<PlcPingResponse> onPing(PlcPingRequest request) {
        if (closed) {
            return closedFailure();
        }
        return submit(() -> {
            try {
                Catalogue cat = catalogue;
                if (cat.size() > 0) {
                    client.values(List.of(cat.tags().getFirst().id()));
                } else {
                    client.tags();
                }
                return new DefaultPlcPingResponse(request, PlcResponseCode.OK);
            } catch (WebApiException e) {
                throw new CompletionException(new PlcRuntimeException("factory-io-web: ping of " + baseUri
                    + " failed: " + e.getMessage(), e));
            }
        }, () -> {
            throw new CompletionException(new PlcRuntimeException("factory-io-web connection to " + baseUri
                + " is closed"));
        });
    }
}
