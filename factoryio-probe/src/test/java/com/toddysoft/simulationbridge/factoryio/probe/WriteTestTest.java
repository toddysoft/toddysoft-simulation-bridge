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

package com.toddysoft.simulationbridge.factoryio.probe;

import com.toddysoft.simulationbridge.factoryio.driver.shm.connection.ShmFixture;
import com.toddysoft.simulationbridge.factoryio.driver.web.connection.Plc;
import com.toddysoft.simulationbridge.factoryio.driver.web.fake.FakeFactoryIo;
import com.toddysoft.simulationbridge.factoryio.driver.web.tag.Direction;
import com.toddysoft.simulationbridge.factoryio.driver.web.tag.TagType;
import org.apache.plc4x.java.api.PlcConnection;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WriteTestTest {

    private ShmFixture fixture;
    private FakeFactoryIo fake;
    private PlcConnection web;
    private PlcConnection shm;
    private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
    private final PrintStream out = new PrintStream(buffer, true, StandardCharsets.UTF_8);

    @BeforeEach
    void open() throws Exception {
        fixture = ShmFixture.fillingTank();
        fake = FakeFactoryIo.start(new SharedScene(fixture));
        web = Plc.open(fake.connectionString());
        shm = fixture.open();
    }

    @AfterEach
    void close() throws Exception {
        web.close();
        shm.close();
        fake.close();
        fixture.close();
    }

    private String text() {
        return buffer.toString(StandardCharsets.UTF_8);
    }

    @Test
    void writesThroughEachDriverAndRestores() throws Exception {
        fixture.set(Direction.OUTPUT, TagType.FLOAT, 0, 2.5f);
        assertTrue(new WriteTest(Duration.ofSeconds(2)).run(web, shm, "name:Fill valve", out), text());
        assertEquals(2.5f, fixture.get(Direction.OUTPUT, TagType.FLOAT, 0));
        String text = text();
        assertTrue(text.contains("original: 2.5"), text);
        assertTrue(text.contains("test value: 3.5"), text);
        assertTrue(text.contains("web -> shm: ok"), text);
        assertTrue(text.contains("shm -> web: ok"), text);
        assertTrue(text.contains("restored: ok"), text);
    }

    @Test
    void bitsAreInvertedAndIntsIncremented() throws Exception {
        assertTrue(new WriteTest(Duration.ofSeconds(2)).run(web, shm, "OUTPUT/BIT/0", out), text());
        assertTrue(text().contains("test value: true"), text());
        assertEquals(false, fixture.get(Direction.OUTPUT, TagType.BIT, 0));
        buffer.reset();
        assertTrue(new WriteTest(Duration.ofSeconds(2)).run(web, shm, "name:SP", out), text());
        assertTrue(text().contains("test value: 1"), text());
    }

    @Test
    void anUnobservedWriteIsReported() throws Exception {
        try (ShmFixture other = ShmFixture.fillingTank(); PlcConnection unrelated = other.open()) {
            // A shared memory that is not the one behind the Web API: the write is not observed.
            assertFalse(new WriteTest(Duration.ofMillis(300)).run(web, unrelated, "name:Fill valve", out), text());
            assertTrue(text().contains("web -> shm: not observed"), text());
        }
        assertEquals(0.0f, fixture.get(Direction.OUTPUT, TagType.FLOAT, 0), "restored");
    }

    @Test
    void webOnly() throws Exception {
        assertTrue(new WriteTest(Duration.ofSeconds(2)).run(web, null, "name:Start light", out), text());
        assertTrue(text().contains("web -> web: ok"), text());
    }

    @Test
    void inputsAndUnknownTagsAreRefused() {
        assertThrows(Options.UsageException.class,
            () -> new WriteTest(Duration.ofSeconds(1)).run(web, shm, "name:Start", out));
        assertThrows(Options.UsageException.class,
            () -> new WriteTest(Duration.ofSeconds(1)).run(web, shm, "name:Nope", out));
        assertEquals(false, fixture.get(Direction.INPUT, TagType.BIT, 0));
    }
}
