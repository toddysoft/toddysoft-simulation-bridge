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

package com.toddysoft.factoryio.bridge.engine;

import com.toddysoft.factoryio.bridge.Bridge;
import com.toddysoft.factoryio.bridge.support.Await;
import com.toddysoft.factoryio.bridge.support.Fixtures;
import com.toddysoft.factoryio.bridge.support.InMemoryDriver;
import org.apache.plc4x.java.api.types.PlcValueType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Coalescing writes: the last value always arrives, changes travel together, failures stay local (FR-013/014, SC-003). */
class WriteQueueTest {

    @TempDir
    Path dir;
    private Bridge bridge;
    private Fixtures.Api api;
    private InMemoryDriver.Device a;
    private InMemoryDriver.Device b;
    private String aId;
    private String bId;

    @BeforeEach
    void start() throws Exception {
        InMemoryDriver.reset();
        a = InMemoryDriver.device("src");
        b = InMemoryDriver.device("dst");
        for (String t : new String[] {"s1", "s2", "s3"}) {
            a.define(t, PlcValueType.DINT);
        }
        for (String t : new String[] {"t1", "t2", "t3"}) {
            b.define(t, PlcValueType.DINT);
        }
        bridge = Fixtures.startBridge(dir);
        api = new Fixtures.Api(bridge.uri());
        aId = Await.connection(api, "Source PLC", "plc", "memory://src?poll-ms=2");
        bId = Await.connection(api, "Target PLC", "plc", "memory://dst");
        Await.connected(bridge, aId);
        Await.connected(bridge, bId);
        for (int i = 1; i <= 3; i++) {
            assertEquals(201, Await.mapping(api, aId, "s" + i + ":DINT", bId, "t" + i + ":DINT").statusCode());
        }
    }

    @AfterEach
    void stop() {
        bridge.close();
    }

    @Test
    void theLastValueOfABurstArrives() {
        b.delayMs = 20;
        for (int i = 0; i < 10_000; i++) {
            a.set("s1", i);
        }
        Await.until("last value", () -> Integer.valueOf(9999).equals(b.object("t1")), Duration.ofSeconds(20));
        assertTrue(b.writes.get() < 10_000, "intermediate values were skipped: " + b.writes.get() + " writes");
    }

    @Test
    void changesTogetherShareOneRequest() throws Exception {
        Await.until("initial values", () -> b.writes.get() >= 3);
        bridge.engine().pause(true);
        a.set("s1", 11);
        a.set("s2", 12);
        a.set("s3", 13);
        Thread.sleep(50);
        int before = b.writeRequests.get();
        bridge.engine().pause(false);
        Await.until("all three", () -> Integer.valueOf(13).equals(b.object("t3")) && Integer.valueOf(11).equals(b.object("t1"))
            && Integer.valueOf(12).equals(b.object("t2")));
        assertEquals(1, b.writeRequests.get() - before, "one write request for three targets");
    }

    @Test
    void aRefusedWriteDoesNotAffectOthers() throws Exception {
        Await.until("initial values", () -> b.writes.get() >= 3);
        b.refuseWrites.add("t2");
        a.set("s1", 21);
        a.set("s2", 22);
        a.set("s3", 23);
        Await.until("t1 and t3", () -> Integer.valueOf(21).equals(b.object("t1")) && Integer.valueOf(23).equals(b.object("t3")));
        String m2 = bridge.engine().config().mappings().get(1).id();
        Await.until("t2 failing", () -> "FAILING".equals(Await.mappingStatus(bridge, m2)));
        String cause = bridge.state().mapping(m2).orElseThrow().cause();
        assertTrue(cause.contains("ACCESS_DENIED"), cause);
        assertEquals("OK", Await.mappingStatus(bridge, bridge.engine().config().mappings().get(0).id()));
    }
}
