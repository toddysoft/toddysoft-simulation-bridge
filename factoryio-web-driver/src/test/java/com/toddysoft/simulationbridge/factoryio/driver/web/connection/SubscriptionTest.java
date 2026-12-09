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

import com.toddysoft.simulationbridge.factoryio.driver.web.LogCapture;
import com.toddysoft.simulationbridge.factoryio.driver.web.fake.FakeFactoryIo;
import org.apache.plc4x.java.api.PlcConnection;
import org.apache.plc4x.java.api.messages.PlcSubscriptionEvent;
import org.apache.plc4x.java.api.messages.PlcSubscriptionResponse;
import org.apache.plc4x.java.api.types.PlcResponseCode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Subscriptions for the Web API driver. */
class SubscriptionTest {

    private static final Duration WAIT = Duration.ofSeconds(3);

    private FakeFactoryIo fake;
    private PlcConnection connection;

    @BeforeEach
    void open() throws Exception {
        fake = FakeFactoryIo.start();
        connection = Plc.open(fake.connectionString("polling-interval-ms=10&catalogue-refresh-ms=50&request-timeout-ms=150"));
    }

    @AfterEach
    void close() throws Exception {
        connection.close();
        fake.close();
    }

    private PlcSubscriptionResponse subscribeChanges(Events events, String... addresses) throws Exception {
        var builder = connection.subscriptionRequestBuilder();
        for (String address : addresses) {
            builder.addChangeOfStateTagAddress(address, address);
        }
        builder.setConsumer(events);
        return builder.build().execute().get(5, TimeUnit.SECONDS);
    }

    private static boolean has(PlcSubscriptionEvent event, String tag, float value) {
        return event.getTagNames().contains(tag) && event.getResponseCode(tag) == PlcResponseCode.OK
            && event.getPlcValue(tag).getFloat() == value;
    }

    @Test
    void oneEventPerChange() throws Exception {
        Events events = new Events();
        PlcSubscriptionResponse response = subscribeChanges(events, "INPUT/FLOAT/0");
        assertEquals(PlcResponseCode.OK, response.getResponseCode("INPUT/FLOAT/0"));
        events.await(e -> has(e, "INPUT/FLOAT/0", 0.0f), WAIT); // the initial value
        for (float value : new float[] {1.0f, 2.5f, 1.0f}) {
            fake.setValue("Level meter", value);
            events.await(e -> has(e, "INPUT/FLOAT/0", value), WAIT);
            Thread.sleep(100); // ten more polls without a change
            assertEquals(0, events.queued(), "exactly one event per change");
        }
        assertEquals(4, events.count());
    }

    @Test
    void cyclicSubscriptionsReportEveryInterval() throws Exception {
        Events events = new Events();
        connection.subscriptionRequestBuilder()
            .addCyclicTagAddress("stop", "INPUT/BIT/1", Duration.ofMillis(50), events)
            .build().execute().get(5, TimeUnit.SECONDS);
        Thread.sleep(600);
        int count = events.count();
        assertTrue(count >= 6 && count <= 16, count + " events in 600 ms at 50 ms");
        PlcSubscriptionEvent event = events.await(WAIT);
        assertTrue(event.getPlcValue("stop").getBoolean());
    }

    @Test
    void aThrowingConsumerDoesNotStopOthers() throws Exception {
        Events tagConsumer = new Events();
        Events registered = new Events();
        try (LogCapture log = LogCapture.start()) {
            PlcSubscriptionResponse response = connection.subscriptionRequestBuilder()
                .setConsumer(e -> {
                    throw new IllegalStateException("request consumer fails");
                })
                .addChangeOfStateTagAddress("level", "INPUT/FLOAT/0", tagConsumer)
                .build().execute().get(5, TimeUnit.SECONDS);
            response.getSubscriptionHandle("level").register(e -> {
                throw new IllegalStateException("registered consumer fails");
            });
            response.getSubscriptionHandle("level").register(registered);
            fake.setValue("Level meter", 4.0f);
            tagConsumer.await(e -> has(e, "level", 4.0f), WAIT);
            registered.await(e -> has(e, "level", 4.0f), WAIT);
            Thread.sleep(50);
            assertTrue(log.lines("ERROR").stream().anyMatch(l -> l.contains("request consumer fails")
                || l.contains("subscription consumer failed")), log.text());
        }
    }

    @Test
    void aThrowingTagConsumerDoesNotStopRegisteredConsumers() throws Exception {
        Events registered = new Events();
        PlcSubscriptionResponse response = connection.subscriptionRequestBuilder()
            .addChangeOfStateTagAddress("level", "INPUT/FLOAT/0", e -> {
                throw new IllegalStateException("tag consumer fails");
            })
            .build().execute().get(5, TimeUnit.SECONDS);
        response.getSubscriptionHandle("level").register(registered);
        fake.setValue("Level meter", 6.0f);
        registered.await(e -> has(e, "level", 6.0f), WAIT);
    }

    @Test
    void aVanishedTagProducesNoEventOfItsOwn() throws Exception {
        Events events = new Events();
        try (LogCapture log = LogCapture.start()) {
            subscribeChanges(events, "INPUT/FLOAT/0", "INPUT/FLOAT/1");
            events.await(e -> e.getTagNames().contains("INPUT/FLOAT/1"), WAIT);
            Thread.sleep(50);
            events.drain();
            fake.removeTag("Flow meter");
            Thread.sleep(150);
            assertEquals(0, events.queued(), "a failing tag alone produces no event");
            fake.setValue("Level meter", 3.0f);
            PlcSubscriptionEvent event = events.await(e -> has(e, "INPUT/FLOAT/0", 3.0f), WAIT);
            assertEquals(PlcResponseCode.NOT_FOUND, event.getResponseCode("INPUT/FLOAT/1"));
            long warnings = log.lines("WARN").stream().filter(l -> l.contains("INPUT/FLOAT/1")).count();
            assertEquals(1, warnings, log.text());
            fake.addTag("Flow meter", 1, "Float", "Input", 0.5f);
            Thread.sleep(150);
            assertTrue(log.lines("INFO").stream().anyMatch(l -> l.contains("INPUT/FLOAT/1")), log.text());
        }
    }

    @Test
    void aStalledServerProducesNoEventsAndPollingResumes() throws Exception {
        Events events = new Events();
        try (LogCapture log = LogCapture.start()) {
            subscribeChanges(events, "INPUT/FLOAT/0");
            events.await(WAIT);
            fake.delay(Duration.ofMillis(400));
            Thread.sleep(500);
            events.drain();
            Thread.sleep(500);
            assertEquals(0, events.queued(), "timed-out polls produce no events");
            assertTrue(log.lines("WARN").stream().anyMatch(l -> l.contains("INPUT/FLOAT/0") && l.contains("REMOTE_BUSY")),
                log.text());
            fake.delay(Duration.ZERO);
            fake.setValue("Level meter", 8.0f);
            events.await(e -> has(e, "INPUT/FLOAT/0", 8.0f), WAIT);
        }
    }

    @Test
    void eventSubscriptionsAreUnsupported() {
        ExecutionException e = assertThrows(ExecutionException.class, () -> connection.subscriptionRequestBuilder()
            .addEventTagAddress("e", "INPUT/BIT/0").build().execute().get(5, TimeUnit.SECONDS));
        assertTrue(e.getCause().getMessage().contains("EVENT"), e.getCause().getMessage());
    }

    @Test
    void closeStopsPolling() throws Exception {
        Events events = new Events();
        subscribeChanges(events, "INPUT/FLOAT/0");
        events.await(WAIT);
        connection.close();
        Thread.sleep(50);
        int requests = fake.requestCount();
        int count = events.count();
        fake.setValue("Level meter", 9.0f);
        Thread.sleep(200);
        assertEquals(requests, fake.requestCount(), "no requests after close");
        assertEquals(count, events.count(), "no events after close");
    }

    @Test
    void ownWritesAreReported() throws Exception {
        Events events = new Events();
        subscribeChanges(events, "OUTPUT/FLOAT/0");
        events.await(WAIT);
        Plc.write(connection, "OUTPUT/FLOAT/0", 7.0f);
        events.await(e -> has(e, "OUTPUT/FLOAT/0", 7.0f), WAIT);
    }
}
