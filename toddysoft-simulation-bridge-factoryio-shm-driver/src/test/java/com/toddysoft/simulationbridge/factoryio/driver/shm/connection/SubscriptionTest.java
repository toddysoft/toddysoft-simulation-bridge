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

import com.toddysoft.simulationbridge.factoryio.engineio.shm.LockResult;
import com.toddysoft.simulationbridge.factoryio.driver.web.LogCapture;
import com.toddysoft.simulationbridge.factoryio.driver.web.connection.Events;
import com.toddysoft.simulationbridge.factoryio.driver.web.connection.Plc;
import com.toddysoft.simulationbridge.factoryio.driver.web.tag.Direction;
import com.toddysoft.simulationbridge.factoryio.driver.web.tag.TagType;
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
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Subscriptions for the shared-memory driver (the cases of the Web API driver's test). */
class SubscriptionTest {

    private static final Duration WAIT = Duration.ofSeconds(3);

    private ShmFixture fixture;
    private PlcConnection connection;

    @BeforeEach
    void open() throws Exception {
        fixture = ShmFixture.fillingTank();
        connection = fixture.open("polling-interval-ms=10&lock-timeout-ms=20");
    }

    @AfterEach
    void close() throws Exception {
        connection.close();
        fixture.close();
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
        subscribeChanges(events, "INPUT/FLOAT/0");
        events.await(e -> has(e, "INPUT/FLOAT/0", 0.0f), WAIT);
        for (float value : new float[] {1.0f, 2.5f, 1.0f}) {
            fixture.set(Direction.INPUT, TagType.FLOAT, 0, value);
            events.await(e -> has(e, "INPUT/FLOAT/0", value), WAIT);
            Thread.sleep(100);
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
    }

    @Test
    void aThrowingConsumerDoesNotStopOthers() throws Exception {
        Events tagConsumer = new Events();
        Events registered = new Events();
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
        fixture.set(Direction.INPUT, TagType.FLOAT, 0, 4.0f);
        tagConsumer.await(e -> has(e, "level", 4.0f), WAIT);
        registered.await(e -> has(e, "level", 4.0f), WAIT);
    }

    @Test
    void aVanishedTagProducesNoEventOfItsOwn() throws Exception {
        Events events = new Events();
        try (LogCapture log = LogCapture.start()) {
            subscribeChanges(events, "INPUT/FLOAT/0", "INPUT/FLOAT/1");
            events.await(e -> e.getTagNames().contains("INPUT/FLOAT/1"), WAIT);
            Thread.sleep(50);
            events.drain();
            fixture.name(Direction.INPUT, TagType.FLOAT, 1, "");
            Thread.sleep(150);
            assertEquals(0, events.queued(), "a failing tag alone produces no event");
            fixture.set(Direction.INPUT, TagType.FLOAT, 0, 3.0f);
            PlcSubscriptionEvent event = events.await(e -> has(e, "INPUT/FLOAT/0", 3.0f), WAIT);
            assertEquals(PlcResponseCode.NOT_FOUND, event.getResponseCode("INPUT/FLOAT/1"));
            assertEquals(1, log.lines("WARN").stream().filter(l -> l.contains("INPUT/FLOAT/1")).count(), log.text());
            fixture.name(Direction.INPUT, TagType.FLOAT, 1, "Flow meter");
            Thread.sleep(150);
            assertTrue(log.lines("INFO").stream().anyMatch(l -> l.contains("INPUT/FLOAT/1")), log.text());
        }
    }

    @Test
    void aBlockedMutexProducesNoEventsAndPollingResumes() throws Exception {
        Events events = new Events();
        try (LogCapture log = LogCapture.start()) {
            subscribeChanges(events, "INPUT/FLOAT/0");
            events.await(WAIT);
            // Hold the mutex as a stalled Factory I/O would; every poll times out after 20 ms.
            assertSame(LockResult.ACQUIRED, fixture.memory().lock(Duration.ofSeconds(1)));
            try {
                Thread.sleep(100);
                events.drain();
                fixture.set(Direction.INPUT, TagType.FLOAT, 0, 5.0f);
                Thread.sleep(200);
                assertEquals(0, events.queued(), "timed-out polls produce no events");
            } finally {
                fixture.memory().unlock();
            }
            events.await(e -> has(e, "INPUT/FLOAT/0", 5.0f), WAIT);
            assertTrue(log.lines("WARN").stream().anyMatch(l -> l.contains("INPUT/FLOAT/0") && l.contains("REMOTE_BUSY")),
                log.text());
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
        int count = events.count();
        fixture.set(Direction.INPUT, TagType.FLOAT, 0, 9.0f);
        Thread.sleep(200);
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
