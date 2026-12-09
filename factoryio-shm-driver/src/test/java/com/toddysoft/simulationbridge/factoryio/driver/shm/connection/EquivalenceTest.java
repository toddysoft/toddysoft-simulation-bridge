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

import com.toddysoft.simulationbridge.factoryio.driver.web.connection.Plc;
import com.toddysoft.simulationbridge.factoryio.driver.web.fake.FakeFactoryIo;
import com.toddysoft.simulationbridge.factoryio.driver.web.tag.Direction;
import com.toddysoft.simulationbridge.factoryio.driver.web.tag.TagType;
import org.apache.plc4x.java.api.PlcConnection;
import org.apache.plc4x.java.api.messages.PlcReadResponse;
import org.apache.plc4x.java.api.messages.PlcWriteResponse;
import org.apache.plc4x.java.api.value.PlcValue;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The same request sequence against the fake Web API and simulated shared memory, seeded
 * with the same scene, gives identical values and response codes.
 */
class EquivalenceTest {

    private static final String[] READ = {
        "INPUT/FLOAT/0", "name:Level meter", "INPUT/BIT/1", "name:Stop", "OUTPUT/INT/240", "name:FACTORY I/O (Running)",
        "INPUT/FLOAT/240", "INPUT/BIT/100", "name:Nope", "OUTPUT/name:Start", "INPUT/name:Start", "name:Start",
        "name:FACTORY I/O (Reset)", "INPUT/WORD/0", "OUTPUT/FLOAT/0", "OUTPUT/FLOAT/1", "OUTPUT/BIT/0", "name:SP"};

    private static final Object[] WRITE = {
        "OUTPUT/FLOAT/0", 5.0f, "name:Discharge valve", 0.1, "OUTPUT/BIT/0", true, "name:SP", 42,
        "INPUT/BIT/0", true, "OUTPUT/INT/1", 1L << 40, "OUTPUT/FLOAT/240", 1.0f, "name:PV", 1.5,
        "OUTPUT/BIT/1", "yes", "name:Nope", 1, "name:Start", true,
        "OUTPUT/WORD/1", 1, "OUTPUT/FLOAT/1", Float.NaN};

    @Test
    void bothDriversAnswerAlike() throws Exception {
        List<String> web = new ArrayList<>();
        List<String> shm = new ArrayList<>();
        try (FakeFactoryIo fake = FakeFactoryIo.start(); ShmFixture fixture = ShmFixture.fillingTank()) {
            fake.setValue("Level meter", 2.75f);
            fixture.set(Direction.INPUT, TagType.FLOAT, 0, 2.75f);
            fake.addTag("Start", 9, "Bit", "Output", false);
            fixture.name(Direction.OUTPUT, TagType.BIT, 9, "Start");
            try (PlcConnection w = Plc.open(fake.connectionString("catalogue-refresh-ms=0")); PlcConnection s = fixture.open()) {
                run(w, web);
                run(s, shm);
            }
        }
        assertEquals(web, shm);
    }

    private static void run(PlcConnection connection, List<String> log) throws Exception {
        record(Plc.read(connection, READ), log, "read 1");
        PlcWriteResponse write = Plc.write(connection, WRITE);
        for (int i = 0; i < WRITE.length; i += 2) {
            String tag = (String) WRITE[i];
            log.add("write " + tag + " -> " + write.getResponseCode(tag));
        }
        record(Plc.read(connection, READ), log, "read 2");
    }

    private static void record(PlcReadResponse response, List<String> log, String step) {
        for (String tag : READ) {
            PlcValue value = response.getPlcValue(tag);
            log.add(step + " " + tag + " -> " + response.getResponseCode(tag)
                + (value == null ? "" : " " + value.getPlcValueType() + " " + value.getObject()));
        }
    }
}
