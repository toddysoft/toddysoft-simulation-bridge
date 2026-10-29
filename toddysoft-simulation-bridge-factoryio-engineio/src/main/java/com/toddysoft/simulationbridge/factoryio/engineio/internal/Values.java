// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio.internal;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteOrder;

/** Little-endian, unaligned encodings of the Engine I/O value types. */
public final class Values {

    private static final ValueLayout.OfShort I16 = ValueLayout.JAVA_SHORT_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN);
    private static final ValueLayout.OfInt I32 = ValueLayout.JAVA_INT_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN);
    private static final ValueLayout.OfLong I64 = ValueLayout.JAVA_LONG_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN);

    private Values() {
    }

    public static boolean getBit(MemorySegment s, long offset) {
        return s.get(ValueLayout.JAVA_BYTE, offset) != 0;
    }

    public static void setBit(MemorySegment s, long offset, boolean value) {
        s.set(ValueLayout.JAVA_BYTE, offset, (byte) (value ? 1 : 0));
    }

    public static int getByte(MemorySegment s, long offset) {
        return Byte.toUnsignedInt(s.get(ValueLayout.JAVA_BYTE, offset));
    }

    public static void setByte(MemorySegment s, long offset, int value) {
        s.set(ValueLayout.JAVA_BYTE, offset, (byte) value);
    }

    public static short getShort(MemorySegment s, long offset) {
        return s.get(I16, offset);
    }

    public static void setShort(MemorySegment s, long offset, short value) {
        s.set(I16, offset, value);
    }

    public static int getInt(MemorySegment s, long offset) {
        return s.get(I32, offset);
    }

    public static void setInt(MemorySegment s, long offset, int value) {
        s.set(I32, offset, value);
    }

    public static long getLong(MemorySegment s, long offset) {
        return s.get(I64, offset);
    }

    public static void setLong(MemorySegment s, long offset, long value) {
        s.set(I64, offset, value);
    }

    /** Reads raw bits, so NaN payloads written by .NET are preserved. */
    public static float getFloat(MemorySegment s, long offset) {
        return Float.intBitsToFloat(s.get(I32, offset));
    }

    /** Writes raw bits (no NaN canonicalisation). */
    public static void setFloat(MemorySegment s, long offset, float value) {
        s.set(I32, offset, Float.floatToRawIntBits(value));
    }

    public static double getDouble(MemorySegment s, long offset) {
        return Double.longBitsToDouble(s.get(I64, offset));
    }

    public static void setDouble(MemorySegment s, long offset, double value) {
        s.set(I64, offset, Double.doubleToRawLongBits(value));
    }

    /** .NET {@code float.Equals}: NaN equals NaN, and 0.0 equals -0.0. */
    public static boolean dotNetEquals(float a, float b) {
        return a == b || (Float.isNaN(a) && Float.isNaN(b));
    }

    /** .NET {@code double.Equals}: NaN equals NaN, and 0.0 equals -0.0. */
    public static boolean dotNetEquals(double a, double b) {
        return a == b || (Double.isNaN(a) && Double.isNaN(b));
    }
}
