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
import org.apache.plc4x.java.api.messages.PlcBrowseItem;
import org.apache.plc4x.java.api.messages.PlcReadResponse;
import org.apache.plc4x.java.api.messages.PlcWriteResponse;
import org.apache.plc4x.java.api.types.PlcResponseCode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Force, release and fault injection through the tag option {@code {mode: ...}}.
 * The fake answers like Factory I/O did on 2026-10-25: release takes ids and releases a force only;
 * always-on/always-off take a boolean switching the fault on or off.
 */
class ModesTest {

    private FakeFactoryIo fake;
    private PlcConnection connection;

    @BeforeEach
    void open() throws Exception {
        fake = FakeFactoryIo.start();
        connection = Plc.open(fake.connectionString("catalogue-refresh-ms=0"));
    }

    @AfterEach
    void close() throws Exception {
        connection.close();
        fake.close();
    }

    private PlcBrowseItem browse(String address) throws Exception {
        List<PlcBrowseItem> items = connection.browseRequestBuilder().addQuery("q", address).build().execute()
            .get(5, TimeUnit.SECONDS).getValues("q");
        assertEquals(1, items.size());
        return items.getFirst();
    }

    @Test
    void forceAndRelease() throws Exception {
        String id = fake.tag("Start light").id();
        fake.clearRequests();
        PlcWriteResponse force = Plc.write(connection, "OUTPUT/BIT/0{mode: force}", true);
        assertEquals(PlcResponseCode.OK, force.getResponseCode("OUTPUT/BIT/0{mode: force}"));
        assertEquals(1, fake.requests().size());
        assertEquals("/api/tag/values-force", fake.requests().getFirst().path());
        assertTrue(fake.requests().getFirst().body().contains(id));
        PlcBrowseItem forced = browse("OUTPUT/BIT/0");
        assertTrue(forced.getOptions().get("forced").getBoolean());
        assertTrue(forced.getOptions().get("forced-value").getBoolean());

        assertTrue(Plc.read(connection, "OUTPUT/BIT/0").getPlcValue("OUTPUT/BIT/0").getBoolean(), "reads the forced value");

        fake.clearRequests();
        PlcWriteResponse release = Plc.write(connection, "name:Start light{mode: release}", "ignored");
        assertEquals(PlcResponseCode.OK, release.getResponseCode("name:Start light{mode: release}"));
        assertEquals("/api/tag/values-release", fake.requests().getFirst().path());
        assertEquals("[\"" + id + "\"]", fake.requests().getFirst().body(), "release takes a list of ids");
        assertFalse(browse("OUTPUT/BIT/0").getOptions().get("forced").getBoolean());
        assertFalse(Plc.read(connection, "OUTPUT/BIT/0").getPlcValue("OUTPUT/BIT/0").getBoolean());
    }

    @Test
    void inputsCanBeForced() throws Exception {
        PlcWriteResponse force = Plc.write(connection, "INPUT/FLOAT/0{mode: force}", 12.5f);
        assertEquals(PlcResponseCode.OK, force.getResponseCode("INPUT/FLOAT/0{mode: force}"));
        assertEquals(12.5f, browse("INPUT/FLOAT/0").getOptions().get("forced-value").getFloat());
    }

    @Test
    void forcedValuesAreChecked() throws Exception {
        PlcWriteResponse write = Plc.write(connection, "OUTPUT/FLOAT/0{mode: force}", Float.NaN,
            "OUTPUT/INT/0{mode: force}", 1L << 40, "OUTPUT/BIT/0{mode: force}", "yes");
        assertEquals(PlcResponseCode.INVALID_DATATYPE, write.getResponseCode("OUTPUT/FLOAT/0{mode: force}"));
        assertEquals(PlcResponseCode.OUT_OF_RANGE, write.getResponseCode("OUTPUT/INT/0{mode: force}"));
        assertEquals(PlcResponseCode.INVALID_DATATYPE, write.getResponseCode("OUTPUT/BIT/0{mode: force}"));
    }

    @Test
    void faultInjectionOnBits() throws Exception {
        // Reset (input bit 2) is false, Stop (input bit 1) is true in the scene.
        fake.clearRequests();
        PlcWriteResponse on = Plc.write(connection, "INPUT/BIT/2{mode: always-on}", true,
            "INPUT/BIT/1{mode: always-off}", true);
        assertEquals(PlcResponseCode.OK, on.getResponseCode("INPUT/BIT/2{mode: always-on}"));
        assertEquals(PlcResponseCode.OK, on.getResponseCode("INPUT/BIT/1{mode: always-off}"));
        List<String> paths = fake.requests().stream().map(FakeFactoryIo.Request::path).sorted().toList();
        assertEquals(List.of("/api/tag/values-alwaysoff", "/api/tag/values-alwayson"), paths);
        PlcReadResponse faulty = Plc.read(connection, "INPUT/BIT/2", "INPUT/BIT/1");
        assertTrue(faulty.getPlcValue("INPUT/BIT/2").getBoolean(), "always on");
        assertFalse(faulty.getPlcValue("INPUT/BIT/1").getBoolean(), "always off");
        assertTrue(browse("INPUT/BIT/2").getOptions().get("short-circuit").getBoolean());
        assertTrue(browse("INPUT/BIT/1").getOptions().get("open-circuit").getBoolean());

        // false removes the fault; release would not.
        Plc.write(connection, "INPUT/BIT/2{mode: always-on}", false, "INPUT/BIT/1{mode: always-off}", false);
        PlcReadResponse healthy = Plc.read(connection, "INPUT/BIT/2", "INPUT/BIT/1");
        assertFalse(healthy.getPlcValue("INPUT/BIT/2").getBoolean());
        assertTrue(healthy.getPlcValue("INPUT/BIT/1").getBoolean());
        assertFalse(browse("INPUT/BIT/2").getOptions().get("short-circuit").getBoolean());
    }

    @Test
    void releaseDoesNotRemoveAFault() throws Exception {
        Plc.write(connection, "INPUT/BIT/2{mode: always-on}", true);
        Plc.write(connection, "INPUT/BIT/2{mode: release}", true);
        assertTrue(browse("INPUT/BIT/2").getOptions().get("short-circuit").getBoolean());
    }

    @Test
    void faultValuesAreBooleans() throws Exception {
        PlcWriteResponse write = Plc.write(connection, "INPUT/BIT/2{mode: always-on}", 1);
        assertEquals(PlcResponseCode.INVALID_DATATYPE, write.getResponseCode("INPUT/BIT/2{mode: always-on}"));
    }

    @Test
    void faultInjectionNeedsABit() throws Exception {
        fake.clearRequests();
        PlcWriteResponse write = Plc.write(connection, "INPUT/FLOAT/0{mode: always-on}", 1.0f,
            "OUTPUT/INT/0{mode: always-off}", 0);
        assertEquals(PlcResponseCode.INVALID_DATATYPE, write.getResponseCode("INPUT/FLOAT/0{mode: always-on}"));
        assertEquals(PlcResponseCode.INVALID_DATATYPE, write.getResponseCode("OUTPUT/INT/0{mode: always-off}"));
        assertEquals(0, fake.requests().size());
    }

    @Test
    void oneRequestPerModeUsed() throws Exception {
        fake.clearRequests();
        Plc.write(connection, "OUTPUT/BIT/0{mode: force}", true, "OUTPUT/BIT/1{mode: force}", true,
            "OUTPUT/BIT/2", true, "INPUT/BIT/1{mode: always-on}", true);
        assertEquals(3, fake.requests().size());
    }

    @Test
    void perItemErrorsAreMapped() throws Exception {
        // The fake refuses fault injection on non-bits with a per-item 400 when asked directly; the driver
        // checks that locally, so use an id the server no longer knows instead.
        fake.removeTag("Stop light");
        PlcWriteResponse write = Plc.write(connection, "OUTPUT/BIT/1{mode: force}", true);
        assertEquals(PlcResponseCode.NOT_FOUND, write.getResponseCode("OUTPUT/BIT/1{mode: force}"));
    }

    @Test
    void aReadWithAModeReadsNormally() throws Exception {
        fake.setValue("Level meter", 4.5f);
        PlcReadResponse read = Plc.read(connection, "INPUT/FLOAT/0{mode: force}");
        assertEquals(PlcResponseCode.OK, read.getResponseCode("INPUT/FLOAT/0{mode: force}"));
        assertEquals(4.5f, read.getPlcValue("INPUT/FLOAT/0{mode: force}").getFloat());
    }
}
