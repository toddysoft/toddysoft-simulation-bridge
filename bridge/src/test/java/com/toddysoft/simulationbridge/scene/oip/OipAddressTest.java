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

package com.toddysoft.simulationbridge.scene.oip;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * OIP addresses and their Modbus points, as OIP's reference documents them (0-based protocol
 * addresses), and the driver addresses of PLC4X's Modbus syntax (1-based). Expected values are worked
 * out by hand from that table, not from the implementation.
 */
class OipAddressTest {

    @ParameterizedTest
    @CsvSource({
        "%IX0.0,  BOOL,  discrete-input:1",
        "%IX2.7,  BOOL,  discrete-input:24",
        "%QX0.0,  BOOL,  coil:1",
        "%QX1.2,  BOOL,  coil:11",
        "%IW0,    INT,   input-register:1:INT",
        "%QW4,    UINT,  holding-register:5:UINT",
        "%IW7,    WORD,  input-register:8:WORD",
        "%ID50,   REAL,  input-register:101:REAL",
        "%QD50,   DINT,  holding-register:101:DINT",
        "%ID0,    UDINT, input-register:1:UDINT",
        "%QD1,    DWORD, holding-register:3:DWORD",
    })
    void translatesToDriverAddresses(String address, String type, String expected) {
        assertEquals(expected, OipAddress.parse(address).driverAddress(type));
    }

    @ParameterizedTest
    @CsvSource({
        "%IX0.0,  true,  discrete input, 0, 1",
        "%QX2.7,  false, coil,           23, 1",
        "%IW9,    true,  input register, 9, 1",
        "%QW9,    false, holding register, 9, 1",
        "%ID50,   true,  input register, 100, 2",
        "%QD50,   false, holding register, 100, 2",
    })
    void knowsItsModbusPoints(String address, boolean sensor, String kind, int first, int count) {
        OipAddress a = OipAddress.parse(address);
        assertEquals(sensor, a.sensor());
        assertEquals(kind, a.pointKind());
        assertEquals(first, a.firstPoint());
        assertEquals(count, a.pointCount());
    }

    @ParameterizedTest
    @CsvSource({
        "%ix0.3,   %IX0.3",
        "' %QX01.2 ', %QX1.2",
        "%IW007,   %IW7",
        "%qd50,    %QD50",
    })
    void normalises(String text, String expected) {
        assertEquals(expected, OipAddress.parse(text).text());
    }

    @ParameterizedTest
    @CsvSource({
        "%MW10,    memory",
        "%MX0.0,   memory",
        "%IB3,     bytes",
        "%QB0,     bytes",
        "%IL1,     64-bit",
        "%QL0,     64-bit",
        "%IX0.8,   malformed",
        "%IX0,     malformed",
        "IX0.0,    malformed",
        "%IW,      malformed",
        "'',       malformed",
        "%ID32768, 65535",
        "%IX8192.0, 65535",
        "%IW65536, 65535",
    })
    void rejectsWithTheKind(String text, String reason) {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> OipAddress.parse(text));
        assertTrue(e.getMessage().contains(reason), e.getMessage());
    }

    @Test
    void acceptsTheLastPoints() {
        assertEquals(65535, OipAddress.parse("%IX8191.7").firstPoint());
        assertEquals(65535, OipAddress.parse("%IW65535").firstPoint());
        assertEquals(65534, OipAddress.parse("%ID32767").firstPoint());
    }

    @ParameterizedTest
    @CsvSource({
        "%IX0.0, INT",
        "%IW0,   BOOL",
        "%IW0,   REAL",
        "%ID0,   INT",
        "%ID0,   LREAL",
        "%QX0.0, STRING",
    })
    void refusesTypesThatDoNotFitTheWidth(String address, String type) {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
            () -> OipAddress.parse(address).driverAddress(type));
        assertTrue(e.getMessage().contains(type), e.getMessage());
    }

    @Test
    void typesPerWidth() {
        assertTrue(OipAddress.parse("%IX0.0").fits("BOOL"));
        for (String type : new String[] {"INT", "UINT", "WORD"}) {
            assertTrue(OipAddress.parse("%IW0").fits(type), type);
        }
        for (String type : new String[] {"DINT", "UDINT", "DWORD", "REAL"}) {
            assertTrue(OipAddress.parse("%QD0").fits(type), type);
        }
        assertFalse(OipAddress.parse("%QD0").fits("WORD"));
    }

    @Test
    void wordsInsideDoubleWordsOverlapOnlyInTheSameArea() {
        OipAddress d50 = OipAddress.parse("%ID50");
        assertTrue(d50.overlaps(OipAddress.parse("%IW100")));
        assertTrue(d50.overlaps(OipAddress.parse("%IW101")));
        assertFalse(d50.overlaps(OipAddress.parse("%IW99")));
        assertFalse(d50.overlaps(OipAddress.parse("%IW102")));
        assertFalse(d50.overlaps(OipAddress.parse("%QW100")), "outputs are another area");
        assertTrue(OipAddress.parse("%QW101").overlaps(OipAddress.parse("%QD50")));
        assertFalse(OipAddress.parse("%IX12.4").overlaps(OipAddress.parse("%IW100")), "bits are not registers");
        assertFalse(d50.overlaps(d50), "an address does not conflict with itself");
    }
}
