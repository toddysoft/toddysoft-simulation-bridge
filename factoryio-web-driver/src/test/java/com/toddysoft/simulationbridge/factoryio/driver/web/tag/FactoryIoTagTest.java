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

package com.toddysoft.simulationbridge.factoryio.driver.web.tag;

import org.apache.plc4x.java.api.exceptions.PlcInvalidTagException;
import org.apache.plc4x.java.api.types.PlcValueType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Address grammar of the factory-io-web driver. */
class FactoryIoTagTest {

    @Test
    void parsesAddressForm() {
        FactoryIoTag tag = FactoryIoTag.of("INPUT/FLOAT/0");
        assertEquals(Direction.INPUT, tag.getDirection());
        assertEquals(TagType.FLOAT, tag.getType());
        assertEquals(0, tag.getAddress());
        assertNull(tag.getName());
        assertEquals(Mode.NORMAL, tag.getMode());
        assertEquals(PlcValueType.REAL, tag.getPlcValueType());
        assertEquals("INPUT/FLOAT/0", tag.getAddressString());
        assertTrue(tag.getArrayInfo().isEmpty());
    }

    @Test
    void directionAndTypeAreCaseInsensitive() {
        FactoryIoTag tag = FactoryIoTag.of("output/bit/496");
        assertEquals(Direction.OUTPUT, tag.getDirection());
        assertEquals(TagType.BIT, tag.getType());
        assertEquals(496, tag.getAddress());
        assertEquals("OUTPUT/BIT/496", tag.getAddressString());
        assertEquals(PlcValueType.BOOL, tag.getPlcValueType());
        assertEquals(PlcValueType.DINT, FactoryIoTag.of("Input/Int/3").getPlcValueType());
    }

    @Test
    void parsesNameForm() {
        FactoryIoTag tag = FactoryIoTag.of("name:Fill valve");
        assertNull(tag.getDirection());
        assertNull(tag.getType());
        assertEquals("Fill valve", tag.getName());
        assertEquals(PlcValueType.NULL, tag.getPlcValueType());
        assertEquals("name:Fill valve", tag.getAddressString());
    }

    @Test
    void nameIsTrimmedAndKeepsItsCase() {
        assertEquals("Fill valve", FactoryIoTag.of("name: Fill valve ").getName());
        assertEquals("fill valve", FactoryIoTag.of("name:fill valve").getName());
        assertEquals(FactoryIoTag.of("name:Fill valve"), FactoryIoTag.of("name: Fill valve "));
        assertNotEquals(FactoryIoTag.of("name:Fill valve"), FactoryIoTag.of("name:fill valve"));
    }

    @Test
    void nameFormKeepsDirection() {
        FactoryIoTag tag = FactoryIoTag.of("OUTPUT/name:Start");
        assertEquals(Direction.OUTPUT, tag.getDirection());
        assertEquals("Start", tag.getName());
        assertEquals("OUTPUT/name:Start", tag.getAddressString());
        assertEquals(Direction.INPUT, FactoryIoTag.of("input/name:Start").getDirection());
    }

    @Test
    void parsesModes() {
        assertEquals(Mode.FORCE, FactoryIoTag.of("OUTPUT/BIT/0{mode: force}").getMode());
        assertEquals(Mode.RELEASE, FactoryIoTag.of("OUTPUT/BIT/0{mode: release}").getMode());
        assertEquals(Mode.ALWAYS_ON, FactoryIoTag.of("INPUT/BIT/1{mode: always-on}").getMode());
        assertEquals(Mode.ALWAYS_OFF, FactoryIoTag.of("INPUT/BIT/1{mode:always-off}").getMode());
        assertEquals(Mode.NORMAL, FactoryIoTag.of("INPUT/BIT/1{mode: normal}").getMode());
        // PLC4X's TagConfigParser syntax quotes words; both forms are accepted.
        assertEquals(Mode.FORCE, FactoryIoTag.of("OUTPUT/BIT/0{mode: 'force'}").getMode());
        assertEquals(Mode.FORCE, FactoryIoTag.of("OUTPUT/BIT/0{mode: \"force\"}").getMode());
        assertEquals(Mode.FORCE, FactoryIoTag.of("OUTPUT/name:Start{mode: force}").getMode());
        assertEquals("Start", FactoryIoTag.of("OUTPUT/name:Start {mode: force}").getName());
    }

    @Test
    void canonicalFormRoundTrips() {
        for (String address : new String[] {"INPUT/FLOAT/0", "OUTPUT/BIT/0{mode: force}", "name:Fill valve",
            "OUTPUT/name:Start{mode: always-off}", "INPUT/INT/255"}) {
            FactoryIoTag tag = FactoryIoTag.of(address);
            assertEquals(address, tag.getAddressString());
            assertEquals(tag, FactoryIoTag.of(tag.getAddressString()));
        }
        assertEquals("OUTPUT/BIT/0", FactoryIoTag.of("OUTPUT/BIT/0{mode: normal}").getAddressString());
    }

    @Test
    void equalityByCanonicalForm() {
        assertEquals(FactoryIoTag.of("input/float/0"), FactoryIoTag.of("INPUT/FLOAT/0"));
        assertEquals(FactoryIoTag.of("input/float/0").hashCode(), FactoryIoTag.of("INPUT/FLOAT/0").hashCode());
        assertNotEquals(FactoryIoTag.of("INPUT/FLOAT/0"), FactoryIoTag.of("OUTPUT/FLOAT/0"));
        assertNotEquals(FactoryIoTag.of("OUTPUT/BIT/0"), FactoryIoTag.of("OUTPUT/BIT/0{mode: force}"));
    }

    @Test
    void addressLimits() {
        assertEquals(511, FactoryIoTag.of("INPUT/BIT/511").getAddress());
        assertEquals(255, FactoryIoTag.of("OUTPUT/FLOAT/255").getAddress());
        PlcInvalidTagException bit = assertThrows(PlcInvalidTagException.class, () -> FactoryIoTag.of("INPUT/BIT/512"));
        assertTrue(bit.getMessage().contains("0-511"), bit.getMessage());
        PlcInvalidTagException integer = assertThrows(PlcInvalidTagException.class, () -> FactoryIoTag.of("INPUT/INT/256"));
        assertTrue(integer.getMessage().contains("0-255"), integer.getMessage());
    }

    @ParameterizedTest
    @ValueSource(strings = {"INPUT/WORD/0", "MEMORY/BIT/0", "INPUT/BIT/0[2]", "INPUT/BIT/0[0..1]", "name:", "name:   ",
        "INPUT/BIT/0{mode: sideways}", "INPUT/BIT/0{other: 1}", "INPUT/BIT", "INPUT/BIT/-1", "INPUT/BIT/x",
        "INPUT/BIT/99999999999", "", "OUTPUT/name:", "BOTH/name:Start", "Name:Start"})
    void rejectsInvalidAddresses(String address) {
        PlcInvalidTagException e = assertThrows(PlcInvalidTagException.class, () -> FactoryIoTag.of(address));
        assertTrue(e.getMessage().contains(address), e.getMessage());
        assertFalse(FactoryIoTag.matches(address));
    }

    @Test
    void matchesValidAddresses() {
        assertTrue(FactoryIoTag.matches("INPUT/FLOAT/0"));
        assertTrue(FactoryIoTag.matches("name:Level meter"));
        assertTrue(FactoryIoTag.matches("OUTPUT/BIT/0{mode: force}"));
    }

    @Test
    void invalidAddressMessageShowsTheExpectedForm() {
        PlcInvalidTagException e = assertThrows(PlcInvalidTagException.class, () -> FactoryIoTag.of("INPUT/WORD/0"));
        assertTrue(e.getMessage().contains("name:"), e.getMessage());
        assertTrue(e.getMessage().contains("BIT|INT|FLOAT"), e.getMessage());
    }
}
