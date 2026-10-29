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

import com.toddysoft.simulationbridge.factoryio.driver.web.fake.FakeFactoryIo;
import org.apache.plc4x.java.api.PlcConnection;
import org.apache.plc4x.java.api.messages.PlcPingResponse;
import org.apache.plc4x.java.api.messages.PlcReadResponse;
import org.apache.plc4x.java.api.messages.PlcWriteResponse;
import org.apache.plc4x.java.api.types.PlcResponseCode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Reading and writing against the fake Factory I/O. */
class ReadWriteTest {

    private FakeFactoryIo fake;
    private PlcConnection connection;

    @BeforeEach
    void open() throws Exception {
        fake = FakeFactoryIo.start();
        // catalogue-refresh-ms=0: the tag list is read at connect only, so request counts are exact.
        connection = Plc.open(fake.connectionString("catalogue-refresh-ms=0"));
    }

    @AfterEach
    void close() throws Exception {
        connection.close();
        fake.close();
    }

    @Test
    void addressAndNameReadTheSameValue() throws Exception {
        fake.setValue("Level meter", 3.25f);
        PlcReadResponse response = Plc.read(connection, "INPUT/FLOAT/0", "name:Level meter", "INPUT/BIT/1");
        assertEquals(PlcResponseCode.OK, response.getResponseCode("INPUT/FLOAT/0"));
        assertEquals(3.25f, response.getPlcValue("INPUT/FLOAT/0").getFloat());
        assertEquals(PlcResponseCode.OK, response.getResponseCode("name:Level meter"));
        assertEquals(3.25f, response.getPlcValue("name:Level meter").getFloat());
        assertTrue(response.getPlcValue("INPUT/BIT/1").getBoolean());
    }

    @Test
    void valuesHaveThePlc4xTypes() throws Exception {
        PlcReadResponse response = Plc.read(connection, "INPUT/BIT/0", "OUTPUT/INT/0", "INPUT/FLOAT/0");
        assertEquals("BOOL", response.getPlcValue("INPUT/BIT/0").getPlcValueType().name());
        assertEquals("DINT", response.getPlcValue("OUTPUT/INT/0").getPlcValueType().name());
        assertEquals("REAL", response.getPlcValue("INPUT/FLOAT/0").getPlcValueType().name());
    }

    @Test
    void writeThenRead() throws Exception {
        PlcWriteResponse write = Plc.write(connection, "OUTPUT/FLOAT/0", 5.0f);
        assertEquals(PlcResponseCode.OK, write.getResponseCode("OUTPUT/FLOAT/0"));
        assertEquals(5.0f, fake.value("Fill valve"));
        assertEquals(5.0f, Plc.read(connection, "OUTPUT/FLOAT/0").getPlcValue("OUTPUT/FLOAT/0").getFloat());
    }

    @Test
    void writesByNameAndOfEveryType() throws Exception {
        PlcWriteResponse write = Plc.write(connection, "name:Start light", true, "name:SP", 42, "name:Discharge valve", 1.5);
        assertEquals(PlcResponseCode.OK, write.getResponseCode("name:Start light"));
        assertEquals(PlcResponseCode.OK, write.getResponseCode("name:SP"));
        assertEquals(PlcResponseCode.OK, write.getResponseCode("name:Discharge valve"));
        assertEquals(true, fake.value("Start light"));
        assertEquals(42, fake.value("SP"));
        assertEquals(1.5f, fake.value("Discharge valve"));
    }

    @Test
    void writingAnInputIsDeniedLocally() throws Exception {
        String startId = fake.tag("Start").id();
        fake.clearRequests();
        PlcWriteResponse write = Plc.write(connection, "OUTPUT/BIT/0", true, "INPUT/BIT/0", true);
        assertEquals(PlcResponseCode.OK, write.getResponseCode("OUTPUT/BIT/0"));
        assertEquals(PlcResponseCode.ACCESS_DENIED, write.getResponseCode("INPUT/BIT/0"));
        assertEquals(true, fake.value("Start light"));
        assertEquals(false, fake.value("Start"));
        assertEquals(1, fake.requests().size());
        assertFalse(fake.requests().getFirst().body().contains(startId), "the input must not be sent");
    }

    @Test
    void writingOnlyAnInputSendsNothing() throws Exception {
        fake.clearRequests();
        PlcWriteResponse write = Plc.write(connection, "name:Start", true);
        assertEquals(PlcResponseCode.ACCESS_DENIED, write.getResponseCode("name:Start"));
        assertEquals(0, fake.requests().size());
    }

    @Test
    void unknownAddressIsNotFoundAndOthersAreUnaffected() throws Exception {
        PlcReadResponse response = Plc.read(connection, "INPUT/BIT/100", "INPUT/BIT/1", "name:Nope");
        assertEquals(PlcResponseCode.NOT_FOUND, response.getResponseCode("INPUT/BIT/100"));
        assertEquals(PlcResponseCode.NOT_FOUND, response.getResponseCode("name:Nope"));
        assertEquals(PlcResponseCode.OK, response.getResponseCode("INPUT/BIT/1"));
        PlcWriteResponse write = Plc.write(connection, "OUTPUT/BIT/100", true, "OUTPUT/BIT/1", true);
        assertEquals(PlcResponseCode.NOT_FOUND, write.getResponseCode("OUTPUT/BIT/100"));
        assertEquals(PlcResponseCode.OK, write.getResponseCode("OUTPUT/BIT/1"));
    }

    @Test
    void ambiguousNameIsAnInvalidAddress() throws Exception {
        fake.addTag("Start", 5, "Bit", "Output", false);
        connection.close();
        connection = Plc.open(fake.connectionString("catalogue-refresh-ms=0"));
        PlcReadResponse response = Plc.read(connection, "name:Start", "OUTPUT/name:Start", "INPUT/name:Start");
        assertEquals(PlcResponseCode.INVALID_ADDRESS, response.getResponseCode("name:Start"));
        assertNull(response.getPlcValue("name:Start"));
        assertEquals(PlcResponseCode.OK, response.getResponseCode("OUTPUT/name:Start"));
        assertEquals(PlcResponseCode.OK, response.getResponseCode("INPUT/name:Start"));
    }

    @Test
    void floatsRoundTripExactly() throws Exception {
        for (float value : new float[] {0.1f, -123.456f, Float.MAX_VALUE, Float.MIN_VALUE, 16777217f}) {
            Plc.write(connection, "OUTPUT/FLOAT/1", value);
            assertEquals(value, fake.value("Discharge valve"));
            assertEquals(value, Plc.read(connection, "OUTPUT/FLOAT/1").getPlcValue("OUTPUT/FLOAT/1").getFloat());
        }
    }

    @Test
    void invalidValuesAreRejectedNotClamped() throws Exception {
        fake.clearRequests();
        PlcWriteResponse write = Plc.write(connection,
            "OUTPUT/FLOAT/0", Float.NaN,
            "OUTPUT/FLOAT/1", Double.POSITIVE_INFINITY,
            "OUTPUT/INT/0", 1L << 40,
            "OUTPUT/INT/1", 1.5,
            "name:SP", "text",
            "OUTPUT/BIT/0", 1,
            "OUTPUT/INT/240", Integer.MAX_VALUE);
        assertEquals(PlcResponseCode.INVALID_DATATYPE, write.getResponseCode("OUTPUT/FLOAT/0"));
        assertEquals(PlcResponseCode.INVALID_DATATYPE, write.getResponseCode("OUTPUT/FLOAT/1"));
        assertEquals(PlcResponseCode.OUT_OF_RANGE, write.getResponseCode("OUTPUT/INT/0"));
        assertEquals(PlcResponseCode.INVALID_DATATYPE, write.getResponseCode("OUTPUT/INT/1"));
        assertEquals(PlcResponseCode.INVALID_DATATYPE, write.getResponseCode("name:SP"));
        assertEquals(PlcResponseCode.INVALID_DATATYPE, write.getResponseCode("OUTPUT/BIT/0"));
        assertEquals(PlcResponseCode.OK, write.getResponseCode("OUTPUT/INT/240"));
        assertEquals(0, fake.value("SP"));
        assertEquals(0.0f, fake.value("Fill valve"));
        assertEquals(Integer.MAX_VALUE, fake.value("FACTORY I/O (Camera Position)"));
    }

    @Test
    void floatTooLargeForAFloatIsOutOfRange() throws Exception {
        PlcWriteResponse write = Plc.write(connection, "OUTPUT/FLOAT/0", 1e300);
        assertEquals(PlcResponseCode.OUT_OF_RANGE, write.getResponseCode("OUTPUT/FLOAT/0"));
    }

    @Test
    void builderCollectedInvalidAddressesAreEchoed() throws Exception {
        PlcReadResponse read = Plc.read(connection, "INPUT/WORD/0", "INPUT/BIT/1");
        assertEquals(PlcResponseCode.INVALID_ADDRESS, read.getResponseCode("INPUT/WORD/0"));
        assertEquals(PlcResponseCode.OK, read.getResponseCode("INPUT/BIT/1"));
        PlcWriteResponse write = Plc.write(connection, "OUTPUT/WORD/0", 1);
        assertEquals(PlcResponseCode.INVALID_ADDRESS, write.getResponseCode("OUTPUT/WORD/0"));
    }

    @Test
    void oneHttpRequestPerPlcRequest() throws Exception {
        fake.clearRequests();
        Plc.read(connection, "INPUT/FLOAT/0", "INPUT/FLOAT/1", "name:Stop", "OUTPUT/INT/0");
        assertEquals(1, fake.requests().size());
        assertEquals("GET", fake.requests().getFirst().method());
        assertEquals("/api/tag/values", fake.requests().getFirst().path());
        fake.clearRequests();
        Plc.write(connection, "OUTPUT/FLOAT/0", 1.0f, "OUTPUT/FLOAT/1", 2.0f, "OUTPUT/BIT/0", true);
        assertEquals(1, fake.requests().size());
        assertEquals("PUT", fake.requests().getFirst().method());
    }

    @Test
    void readingOnlyUnknownTagsSendsNothing() throws Exception {
        fake.clearRequests();
        Plc.read(connection, "INPUT/BIT/100");
        assertEquals(0, fake.requests().size());
    }

    @Test
    void ping() throws Exception {
        PlcPingResponse response = connection.ping().get(5, TimeUnit.SECONDS);
        assertEquals(PlcResponseCode.OK, response.getResponseCode());
        fake.close();
        ExecutionException e = assertThrows(ExecutionException.class, () -> connection.ping().get(5, TimeUnit.SECONDS));
        assertTrue(e.getCause().getMessage().contains("127.0.0.1"), e.getCause().getMessage());
    }
}
