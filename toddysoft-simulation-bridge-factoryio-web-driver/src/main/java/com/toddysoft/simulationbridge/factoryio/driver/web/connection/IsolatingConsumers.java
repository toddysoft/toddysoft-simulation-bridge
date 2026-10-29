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

import org.apache.plc4x.java.api.messages.PlcSubscriptionEvent;
import org.apache.plc4x.java.api.messages.PlcSubscriptionRequest;
import org.apache.plc4x.java.api.model.PlcSubscriptionTag;
import org.apache.plc4x.java.spi.drivers.functions.PlcSubscriber;
import org.apache.plc4x.java.spi.drivers.messages.DefaultPlcSubscriptionRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Keeps a throwing subscription consumer from affecting others.
 *
 * <p>PLC4X 1.0.0's {@code PollingSubscriptionConnectionBase} calls the request consumer, the tag
 * consumers and the registered consumers one after another inside one {@code try}, so an exception
 * in one of them skips the rest. The Factory I/O connections therefore wrap every consumer before it
 * reaches the base: a wrapper catches, logs (ERROR) and returns.
 */
public final class IsolatingConsumers {

    private static final Logger LOGGER = LoggerFactory.getLogger(IsolatingConsumers.class);

    private IsolatingConsumers() {
    }

    /** A consumer that logs instead of throwing; {@code null} stays {@code null}. */
    public static Consumer<PlcSubscriptionEvent> wrap(Consumer<PlcSubscriptionEvent> consumer) {
        if (consumer == null || consumer instanceof Isolated) {
            return consumer;
        }
        return new Isolated(consumer);
    }

    /** The same request with every consumer wrapped. */
    public static PlcSubscriptionRequest isolate(PlcSubscriptionRequest request, PlcSubscriber subscriber) {
        LinkedHashMap<String, PlcSubscriptionTag> tags = new LinkedHashMap<>();
        Map<String, Consumer<PlcSubscriptionEvent>> tagConsumers = new LinkedHashMap<>();
        for (String name : request.getTagNames()) {
            tags.put(name, request.getTag(name));
            Consumer<PlcSubscriptionEvent> tagConsumer = request.getTagConsumer(name);
            if (tagConsumer != null) {
                tagConsumers.put(name, wrap(tagConsumer));
            }
        }
        return new DefaultPlcSubscriptionRequest(subscriber, tags, wrap(request.getConsumer()), tagConsumers);
    }

    private record Isolated(Consumer<PlcSubscriptionEvent> delegate) implements Consumer<PlcSubscriptionEvent> {
        @Override
        public void accept(PlcSubscriptionEvent event) {
            try {
                delegate.accept(event);
            } catch (RuntimeException | Error e) {
                if (e instanceof VirtualMachineError) {
                    throw e;
                }
                LOGGER.error("subscription consumer failed for tags {}: {}", event.getTagNames(), e.toString(), e);
            }
        }
    }
}
