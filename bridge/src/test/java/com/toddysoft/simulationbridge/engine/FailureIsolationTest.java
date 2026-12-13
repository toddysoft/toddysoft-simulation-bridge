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

import com.toddysoft.simulationbridge.Bridge;
import com.toddysoft.simulationbridge.state.ConnectionState;
import com.toddysoft.simulationbridge.support.Await;
import com.toddysoft.simulationbridge.support.Fixtures;
import com.toddysoft.simulationbridge.support.InMemoryDriver;
import com.toddysoft.simulationbridge.factoryio.driver.web.fake.FakeFactoryIo;
import org.apache.plc4x.java.api.types.PlcValueType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A failing connection only affects its own mappings and recovers by itself. */
class FailureIsolationTest {

    @TempDir
    Path dir;
    private FakeFactoryIo fake;
    private Bridge bridge;
    private Fixtures.Api api;
    private String scene;
    private String a;
    private String b;
    private String c;

    @BeforeEach
    void start() throws Exception {
        InMemoryDriver.reset();
        for (String name : new String[] {"pa", "pb", "pc"}) {
            InMemoryDriver.device(name).define("level", PlcValueType.REAL).define("out", PlcValueType.REAL);
        }
        fake = FakeFactoryIo.start();
        fake.keepAlive(true);
        bridge = Fixtures.startBridge(dir);
        bridge.engine().backoff(new Backoff(Duration.ofMillis(50), Duration.ofMillis(200)));
        api = new Fixtures.Api(bridge.uri());
        scene = Await.connection(api, "Scene", "scene", fake.connectionString("polling-interval-ms=5&catalogue-refresh-ms=0"));
        a = Await.connection(api, "A", "plc", "memory://pa");
        b = Await.connection(api, "B", "plc", "memory://pb");
        c = Await.connection(api, "C", "plc", "memory://pc");
        for (String id : new String[] {scene, a, b, c}) {
            Await.connected(bridge, id);
        }
        for (String id : new String[] {a, b, c}) {
            assertEquals(201, Await.mapping(api, scene, "INPUT/FLOAT/0", id, "level:REAL").statusCode());
        }
        assertEquals(201, Await.mapping(api, a, "out:REAL", c, "out:REAL").statusCode());
    }

    @AfterEach
    void stop() {
        bridge.close();
        fake.close();
    }

    private ConnectionState state(String id) {
        return bridge.state().connection(id).orElseThrow();
    }

    @Test
    void aDriverThrowingAnErrorFailsVisiblyAndIsRetried() throws Exception {
        // A driver missing a library throws NoClassDefFoundError (an Error, not an Exception) from
        // getConnection; that must not end the connection's worker.
        InMemoryDriver.Device pd = InMemoryDriver.device("pd").define("in", PlcValueType.REAL);
        pd.linkageError = true;
        String d = Await.connection(api, "D", "plc", "memory://pd");
        Await.until("D failing", () -> state(d).status() == ConnectionState.Status.FAILING);
        assertTrue(state(d).error().contains("MissingLibraryClass"), state(d).error());
        int attempts = pd.openAttempts.get();
        Await.until("D retried", () -> pd.openAttempts.get() > attempts);
        pd.linkageError = false;
        Await.until("D connected", () -> state(d).status() == ConnectionState.Status.CONNECTED, Duration.ofSeconds(5));
        assertEquals(ConnectionState.Status.CONNECTED, state(a).status());
    }

    @Test
    void aConnectionAnsweringOnlyErrorsIsReopened() throws Exception {
        // A driver can lose its channel without noticing: the connection still says it is connected, but every
        // read and write comes back with an error code. The bridge reopens it once nothing has been answered
        // for a while.
        bridge.engine().unanswered(Duration.ofMillis(500));
        InMemoryDriver.Device pb = InMemoryDriver.device("pb");
        fake.setValue("Level meter", 1.0f);
        Await.until("initial", () -> Float.valueOf(1.0f).equals(pb.object("level")));
        int connects = pb.connects.get();

        pb.wedgeOpenConnections();
        fake.setValue("Level meter", 2.0f);
        Await.until("B reopened", () -> pb.connects.get() > connects, Duration.ofSeconds(5));
        Await.until("B has the current level", () -> Float.valueOf(2.0f).equals(pb.object("level")),
            Duration.ofSeconds(5));
        Await.until("B connected", () -> state(b).status() == ConnectionState.Status.CONNECTED, Duration.ofSeconds(5));
    }

    @Test
    void aConnectionWithOnlyMissingTagsIsNotReopened() throws Exception {
        // Tags that do not exist are a configuration matter, not a dead connection.
        bridge.engine().unanswered(Duration.ofMillis(300));
        InMemoryDriver.Device pb = InMemoryDriver.device("pb");
        fake.setValue("Level meter", 1.0f);
        Await.until("initial", () -> Float.valueOf(1.0f).equals(pb.object("level")));
        int connects = pb.connects.get();
        pb.missing.add("level");
        for (int i = 0; i < 10; i++) {
            fake.setValue("Level meter", 3.0f + i);
            Thread.sleep(150);
        }
        assertEquals(connects, pb.connects.get(), "not reopened");
    }

    @Test
    void aFailingPlcAffectsOnlyItsMappingsAndRecovers() throws Exception {
        InMemoryDriver.Device pb = InMemoryDriver.device("pb");
        fake.setValue("Level meter", 1.0f);
        Await.until("initial", () -> Float.valueOf(1.0f).equals(pb.object("level")));

        pb.down = true;
        Await.until("B failing", () -> state(b).status() == ConnectionState.Status.FAILING);
        ConnectionState failing = state(b);
        assertNotNull(failing.error());
        assertNotNull(failing.since());
        assertNotNull(failing.nextAttempt());
        String bMapping = bridge.engine().config().mappings().get(1).id();
        Await.until("B's mapping failing", () -> "FAILING".equals(Await.mappingStatus(bridge, bMapping)));
        assertTrue(bridge.state().mapping(bMapping).orElseThrow().cause().contains("'B'"));

        // A and C keep working.
        fake.setValue("Level meter", 2.0f);
        InMemoryDriver.device("pa").set("out", 5.0f);
        Await.until("A and C", () -> Float.valueOf(2.0f).equals(InMemoryDriver.device("pa").object("level"))
            && Float.valueOf(2.0f).equals(InMemoryDriver.device("pc").object("level"))
            && Float.valueOf(5.0f).equals(InMemoryDriver.device("pc").object("out")));

        // B comes back by itself and gets the current value.
        pb.down = false;
        Await.until("B connected again", () -> state(b).status() == ConnectionState.Status.CONNECTED, Duration.ofSeconds(5));
        Await.until("B has the current level", () -> Float.valueOf(2.0f).equals(pb.object("level")));
        Await.until("B's mapping ok", () -> "OK".equals(Await.mappingStatus(bridge, bMapping)));
        assertTrue(pb.connects.get() >= 2, "reconnected");
    }

    @Test
    void theLastValueIsRewrittenAfterReconnect() throws Exception {
        InMemoryDriver.Device pb = InMemoryDriver.device("pb");
        fake.setValue("Level meter", 4.0f);
        Await.until("initial", () -> Float.valueOf(4.0f).equals(pb.object("level")));
        pb.down = true;
        Await.until("B failing", () -> state(b).status() == ConnectionState.Status.FAILING);
        pb.set("level", 0.0f); // the PLC restarted and lost the value
        long before = pb.writtenAt("level");
        pb.down = false;
        Await.until("rewritten", () -> pb.writtenAt("level") > before && Float.valueOf(4.0f).equals(pb.object("level")),
            Duration.ofSeconds(5));
    }

    @Test
    void sceneFailuresShowAndRecover() throws Exception {
        fake.setValue("Level meter", 6.0f);
        String aMapping = bridge.engine().config().mappings().get(0).id();
        Await.until("ok", () -> "OK".equals(Await.mappingStatus(bridge, aMapping)));
        fake.failWith(500);
        Await.until("scene mapping failing", () -> "FAILING".equals(Await.mappingStatus(bridge, aMapping)), Duration.ofSeconds(5));
        fake.failWith(0);
        fake.setValue("Level meter", 6.5f);
        Await.until("recovered", () -> Float.valueOf(6.5f).equals(InMemoryDriver.device("pa").object("level"))
            && "OK".equals(Await.mappingStatus(bridge, aMapping)), Duration.ofSeconds(5));
    }

    @Test
    void aMissingDriverAffectsOnlyItsConnection() throws Exception {
        String missing = Await.connection(api, "Missing", "plc", "nodriver://x");
        Await.until("driver missing", () -> state(missing).status() == ConnectionState.Status.DRIVER_MISSING);
        assertTrue(state(missing).error().contains("memory"), state(missing).error());
        fake.setValue("Level meter", 8.0f);
        Await.until("others still work", () -> Float.valueOf(8.0f).equals(InMemoryDriver.device("pc").object("level")));
    }
}
