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

package com.toddysoft.factoryio.bridge.values;

import org.apache.plc4x.java.api.types.PlcValueType;
import org.junit.jupiter.api.Test;

import java.math.BigInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Research R5 / spec FR-011: lossless conversion only, no clamping, no rounding. */
class ConversionTest {

    @Test
    void typeClasses() {
        assertEquals(TypeClass.BOOLEAN, TypeClass.of(PlcValueType.BOOL));
        for (PlcValueType t : new PlcValueType[] {PlcValueType.SINT, PlcValueType.USINT, PlcValueType.INT,
            PlcValueType.UINT, PlcValueType.DINT, PlcValueType.UDINT, PlcValueType.LINT, PlcValueType.ULINT,
            PlcValueType.BYTE, PlcValueType.WORD, PlcValueType.DWORD, PlcValueType.LWORD}) {
            assertEquals(TypeClass.INTEGER, TypeClass.of(t), t.name());
        }
        assertEquals(TypeClass.FLOAT, TypeClass.of(PlcValueType.REAL));
        assertEquals(TypeClass.FLOAT, TypeClass.of(PlcValueType.LREAL));
        assertEquals(TypeClass.TEXT, TypeClass.of(PlcValueType.STRING));
        assertEquals(TypeClass.TEXT, TypeClass.of(PlcValueType.WCHAR));
        assertEquals(TypeClass.OTHER, TypeClass.of(PlcValueType.TIME));
        assertEquals(TypeClass.UNKNOWN, TypeClass.of(PlcValueType.NULL));
        assertEquals(TypeClass.UNKNOWN, TypeClass.of(null));
    }

    @Test
    void pairsAllowedWhenCreated() {
        assertTrue(Conversion.compatible(PlcValueType.BOOL, PlcValueType.BOOL).isEmpty());
        assertTrue(Conversion.compatible(PlcValueType.INT, PlcValueType.DINT).isEmpty());
        assertTrue(Conversion.compatible(PlcValueType.DINT, PlcValueType.REAL).isEmpty());
        assertTrue(Conversion.compatible(PlcValueType.REAL, PlcValueType.INT).isEmpty());
        assertTrue(Conversion.compatible(PlcValueType.REAL, PlcValueType.LREAL).isEmpty());
        assertTrue(Conversion.compatible(PlcValueType.STRING, PlcValueType.WSTRING).isEmpty());
        assertTrue(Conversion.compatible(PlcValueType.TIME, PlcValueType.TIME).isEmpty());
        assertTrue(Conversion.compatible(PlcValueType.NULL, PlcValueType.BOOL).isEmpty(), "unknown is checked at run time");
    }

    @Test
    void pairsRefusedWhenCreatedNameBothTypes() {
        String reason = Conversion.compatible(PlcValueType.STRING, PlcValueType.BOOL).orElseThrow();
        assertTrue(reason.contains("STRING") && reason.contains("BOOL"), reason);
        assertFalse(Conversion.compatible(PlcValueType.BOOL, PlcValueType.INT).isEmpty());
        assertFalse(Conversion.compatible(PlcValueType.INT, PlcValueType.BOOL).isEmpty());
        assertFalse(Conversion.compatible(PlcValueType.TIME, PlcValueType.DATE).isEmpty());
        assertFalse(Conversion.compatible(PlcValueType.REAL, PlcValueType.STRING).isEmpty());
    }

    @Test
    void integersAreRangeChecked() {
        assertEquals((short) 32767, Conversion.convert(32767L, PlcValueType.INT).value());
        assertFalse(Conversion.convert(70000, PlcValueType.INT).ok());
        assertTrue(Conversion.convert(70000, PlcValueType.INT).message().contains("70000"));
        assertEquals((byte) -128, Conversion.convert(-128, PlcValueType.SINT).value());
        assertFalse(Conversion.convert(-1, PlcValueType.USINT).ok());
        assertFalse(Conversion.convert(-1, PlcValueType.WORD).ok());
        assertEquals((short) 255, Conversion.convert(255, PlcValueType.USINT).value());
        assertEquals(65535, Conversion.convert(65535, PlcValueType.UINT).value());
        assertEquals(4294967295L, Conversion.convert(4294967295L, PlcValueType.UDINT).value());
        assertEquals(new BigInteger("18446744073709551615"),
            Conversion.convert(new BigInteger("18446744073709551615"), PlcValueType.ULINT).value());
        assertFalse(Conversion.convert(new BigInteger("18446744073709551616"), PlcValueType.ULINT).ok());
        assertEquals(Long.MIN_VALUE, Conversion.convert(Long.MIN_VALUE, PlcValueType.LINT).value());
    }

    @Test
    void floatsToIntegersOnlyForWholeNumbers() {
        assertEquals(3, Conversion.convert(3.0, PlcValueType.DINT).value());
        assertFalse(Conversion.convert(3.7, PlcValueType.DINT).ok());
        assertTrue(Conversion.convert(3.7, PlcValueType.DINT).message().contains("3.7"));
        assertFalse(Conversion.convert(Double.NaN, PlcValueType.DINT).ok());
        assertFalse(Conversion.convert(Double.POSITIVE_INFINITY, PlcValueType.LINT).ok());
        assertFalse(Conversion.convert(1e20, PlcValueType.LINT).ok());
        assertEquals((short) 13824, Conversion.convert(13824.0f, PlcValueType.INT).value());
    }

    @Test
    void numbersToFloats() {
        assertEquals(5.0f, Conversion.convert(5, PlcValueType.REAL).value());
        assertEquals(0.1f, Conversion.convert(0.1f, PlcValueType.REAL).value());
        assertEquals(0.1, Conversion.convert(0.1, PlcValueType.LREAL).value());
        assertFalse(Conversion.convert(1e300, PlcValueType.REAL).ok(), "too large for a float");
        assertEquals(Float.NaN, Conversion.convert(Float.NaN, PlcValueType.REAL).value(), "float to float keeps NaN");
    }

    @Test
    void booleansAndText() {
        assertEquals(true, Conversion.convert(true, PlcValueType.BOOL).value());
        assertFalse(Conversion.convert(1, PlcValueType.BOOL).ok());
        assertFalse(Conversion.convert(true, PlcValueType.INT).ok());
        assertEquals("abc", Conversion.convert("abc", PlcValueType.STRING).value());
        assertFalse(Conversion.convert("5", PlcValueType.REAL).ok());
    }

    @Test
    void unknownTargetTypePassesTheValueOn() {
        assertEquals(3.5, Conversion.convert(3.5, PlcValueType.NULL).value());
        assertEquals(3.5, Conversion.convert(3.5, null).value());
    }
}
