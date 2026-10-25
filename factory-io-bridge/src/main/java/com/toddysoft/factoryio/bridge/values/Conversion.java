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
import org.apache.plc4x.java.api.value.PlcValue;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Optional;

/**
 * Lossless conversion of values between PLC4X value types (spec FR-011, research R5): booleans to
 * booleans; integers to integers and floating point; floating point to integers only for whole numbers;
 * every number only if it fits the target's range; text to text; other types only to the same type.
 * Nothing is clamped, rounded or truncated.
 */
public final class Conversion {

    /**
     * The outcome of converting one value.
     *
     * @param value   the Java value to hand to the driver (Boolean, Byte, Short, Integer, Long, BigInteger,
     *                Float, Double, String, or the original PLC4X value for other types)
     * @param message why it could not be converted, or {@code null}
     */
    public record Result(Object value, String message) {

        public boolean ok() {
            return message == null;
        }

        static Result of(Object value) {
            return new Result(value, null);
        }

        static Result fail(String message) {
            return new Result(null, message);
        }
    }

    private static final BigInteger ULINT_MAX = BigInteger.ONE.shiftLeft(64).subtract(BigInteger.ONE);

    private Conversion() {
    }

    /** Whether values of {@code source} can ever be written to {@code target}; empty if yes, else the reason. */
    public static Optional<String> compatible(PlcValueType source, PlcValueType target) {
        TypeClass s = TypeClass.of(source);
        TypeClass t = TypeClass.of(target);
        if (s == TypeClass.UNKNOWN || t == TypeClass.UNKNOWN) {
            return Optional.empty();
        }
        boolean ok = switch (s) {
            case BOOLEAN -> t == TypeClass.BOOLEAN;
            case INTEGER, FLOAT -> t == TypeClass.INTEGER || t == TypeClass.FLOAT;
            case TEXT -> t == TypeClass.TEXT;
            case OTHER -> source == target;
            case UNKNOWN -> true;
        };
        return ok ? Optional.empty() : Optional.of("a " + source + " value cannot be written to a " + target + " tag");
    }

    /** Converts a value (a PLC4X value or a plain Java value) for a target of the given type. */
    public static Result convert(Object input, PlcValueType target) {
        Object value = input instanceof PlcValue v ? v.getObject() : input;
        TypeClass t = TypeClass.of(target);
        if (t == TypeClass.UNKNOWN) {
            return Result.of(value);
        }
        if (value == null) {
            return Result.fail("no value");
        }
        return switch (t) {
            case BOOLEAN -> value instanceof Boolean b ? Result.of(b)
                : Result.fail("a " + target + " tag takes a boolean, not " + value);
            case INTEGER -> toInteger(value, target);
            case FLOAT -> toFloat(value, target);
            case TEXT -> value instanceof String || value instanceof Character ? Result.of(value.toString())
                : Result.fail("a " + target + " tag takes text, not " + value);
            case OTHER -> input instanceof PlcValue v && v.getPlcValueType() == target ? Result.of(v)
                : Result.fail("a " + target + " tag takes only " + target + " values");
            case UNKNOWN -> Result.of(value);
        };
    }

    private static Result toInteger(Object value, PlcValueType target) {
        BigInteger integer;
        if (value instanceof Byte || value instanceof Short || value instanceof Integer || value instanceof Long) {
            integer = BigInteger.valueOf(((Number) value).longValue());
        } else if (value instanceof BigInteger b) {
            integer = b;
        } else if (value instanceof Float || value instanceof Double || value instanceof BigDecimal) {
            double d = ((Number) value).doubleValue();
            if (!Double.isFinite(d)) {
                return Result.fail(d + " is not a number a " + target + " tag can take");
            }
            BigDecimal exact = value instanceof BigDecimal bd ? bd : new BigDecimal(value.toString());
            try {
                integer = exact.toBigIntegerExact();
            } catch (ArithmeticException e) {
                return Result.fail(value + " is not a whole number (a " + target + " tag takes whole numbers; use "
                    + "rounding in the mapping's transformation)");
            }
        } else {
            return Result.fail("a " + target + " tag takes a number, not " + value);
        }
        BigInteger[] range = range(target);
        if (integer.compareTo(range[0]) < 0 || integer.compareTo(range[1]) > 0) {
            return Result.fail(integer + " is outside the range of " + target + " (" + range[0] + " to " + range[1] + ")");
        }
        return Result.of(switch (target) {
            case SINT -> integer.byteValue();
            case USINT, BYTE, INT -> integer.shortValue();
            case UINT, WORD, DINT -> integer.intValue();
            case UDINT, DWORD, LINT -> integer.longValue();
            default -> integer; // ULINT, LWORD
        });
    }

    private static BigInteger[] range(PlcValueType type) {
        return switch (type) {
            case SINT -> bounds(Byte.MIN_VALUE, Byte.MAX_VALUE);
            case USINT, BYTE -> bounds(0, 255);
            case INT -> bounds(Short.MIN_VALUE, Short.MAX_VALUE);
            case UINT, WORD -> bounds(0, 65535);
            case DINT -> bounds(Integer.MIN_VALUE, Integer.MAX_VALUE);
            case UDINT, DWORD -> bounds(0, 4294967295L);
            case LINT -> bounds(Long.MIN_VALUE, Long.MAX_VALUE);
            default -> new BigInteger[] {BigInteger.ZERO, ULINT_MAX};
        };
    }

    private static BigInteger[] bounds(long min, long max) {
        return new BigInteger[] {BigInteger.valueOf(min), BigInteger.valueOf(max)};
    }

    private static Result toFloat(Object value, PlcValueType target) {
        if (!(value instanceof Number number) ) {
            return Result.fail("a " + target + " tag takes a number, not " + value);
        }
        if (target == PlcValueType.LREAL) {
            return Result.of(number.doubleValue());
        }
        if (value instanceof Float f) {
            return Result.of(f);
        }
        double d = number.doubleValue();
        if (Double.isFinite(d) && Math.abs(d) > Float.MAX_VALUE) {
            return Result.fail(d + " is outside the range of REAL");
        }
        return Result.of((float) d);
    }
}
