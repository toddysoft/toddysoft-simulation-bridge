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

import org.apache.plc4x.java.api.types.PlcResponseCode;
import org.apache.plc4x.java.api.value.PlcValue;
import org.apache.plc4x.java.spi.values.PlcBOOL;
import org.apache.plc4x.java.spi.values.PlcDINT;
import org.apache.plc4x.java.spi.values.PlcREAL;

import java.math.BigDecimal;
import java.math.BigInteger;

/**
 * Value rules shared by both Factory I/O drivers: bits are {@code BOOL}, ints {@code DINT} (32-bit),
 * floats {@code REAL} (32-bit). Writes are checked, never clamped.
 */
public final class TagValues {

    private static final BigInteger INT_MIN = BigInteger.valueOf(Integer.MIN_VALUE);
    private static final BigInteger INT_MAX = BigInteger.valueOf(Integer.MAX_VALUE);

    /**
     * The result of checking a value for writing.
     *
     * @param value   {@code Boolean}, {@code Integer} or {@code Float} if {@code code} is OK
     * @param code    {@code OK}, {@code INVALID_DATATYPE} or {@code OUT_OF_RANGE}
     * @param message why it was rejected
     */
    public record Conversion(Object value, PlcResponseCode code, String message) {

        public boolean ok() {
            return code == PlcResponseCode.OK;
        }

        static Conversion of(Object value) {
            return new Conversion(value, PlcResponseCode.OK, null);
        }

        static Conversion invalid(String message) {
            return new Conversion(null, PlcResponseCode.INVALID_DATATYPE, message);
        }

        static Conversion outOfRange(String message) {
            return new Conversion(null, PlcResponseCode.OUT_OF_RANGE, message);
        }
    }

    private TagValues() {
    }

    /** The PLC4X value of a {@code Boolean}, {@code Integer} or {@code Float} of the given type. */
    public static PlcValue toPlcValue(TagType type, Object value) {
        return switch (type) {
            case BIT -> new PlcBOOL((Boolean) value);
            case INT -> new PlcDINT((Integer) value);
            case FLOAT -> new PlcREAL((Float) value);
        };
    }

    /**
     * Checks a value for writing to a tag of the given type: a bit takes a boolean; an int takes an
     * integer within 32 bits ({@code OUT_OF_RANGE} otherwise); a float takes any finite number that
     * fits a 32-bit float. Everything else, including text, lists and non-finite floats, is
     * {@code INVALID_DATATYPE}.
     */
    public static Conversion forWrite(TagType type, PlcValue value) {
        if (value == null || value.isNull()) {
            return Conversion.invalid("no value");
        }
        if (value.isList() || value.isStruct()) {
            return Conversion.invalid("arrays and structures are not supported");
        }
        Object o = value.getObject();
        return switch (type) {
            case BIT -> o instanceof Boolean b ? Conversion.of(b)
                : Conversion.invalid("a bit takes a boolean, not " + describe(value));
            case INT -> forInt(o, value);
            case FLOAT -> forFloat(o, value);
        };
    }

    private static Conversion forInt(Object o, PlcValue value) {
        BigInteger integer;
        if (o instanceof Byte || o instanceof Short || o instanceof Integer || o instanceof Long) {
            integer = BigInteger.valueOf(((Number) o).longValue());
        } else if (o instanceof BigInteger b) {
            integer = b;
        } else {
            return Conversion.invalid("an int takes an integer, not " + describe(value));
        }
        if (integer.compareTo(INT_MIN) < 0 || integer.compareTo(INT_MAX) > 0) {
            return Conversion.outOfRange(integer + " does not fit a 32-bit int");
        }
        return Conversion.of(integer.intValue());
    }

    private static Conversion forFloat(Object o, PlcValue value) {
        if (o instanceof Float f) {
            return Float.isFinite(f) ? Conversion.of(f) : Conversion.invalid("non-finite float " + f);
        }
        double d;
        if (o instanceof Double v) {
            d = v;
        } else if (o instanceof BigDecimal v) {
            d = v.doubleValue();
        } else if (o instanceof Byte || o instanceof Short || o instanceof Integer || o instanceof Long
            || o instanceof BigInteger) {
            return Conversion.of(((Number) o).floatValue());
        } else {
            return Conversion.invalid("a float takes a number, not " + describe(value));
        }
        if (!Double.isFinite(d)) {
            return Conversion.invalid("non-finite float " + d);
        }
        if (Math.abs(d) > Float.MAX_VALUE) {
            return Conversion.outOfRange(d + " does not fit a 32-bit float");
        }
        return Conversion.of((float) d);
    }

    private static String describe(PlcValue value) {
        return value.getPlcValueType() + " " + value.getObject();
    }
}
