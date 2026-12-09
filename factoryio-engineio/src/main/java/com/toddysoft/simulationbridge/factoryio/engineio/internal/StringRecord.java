// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio.internal;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteOrder;

/**
 * The 137-byte string record used for names and string values: a length byte (UTF-16LE byte
 * count, capped at 128), a 64-bit hash, and 128 bytes of UTF-16LE payload.
 */
public final class StringRecord {

    public static final int SIZE = 137;
    public static final int MAX_UNITS = 64;

    private static final int MAX_BYTES = 128;
    private static final long HASH_OFFSET = 1;
    private static final long PAYLOAD_OFFSET = 9;
    private static final long HASH_SEED = 3074457345618258791L;
    private static final long HASH_FACTOR = 3074457345618258799L;

    private static final ValueLayout.OfLong U64 = ValueLayout.JAVA_LONG_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN);
    private static final ValueLayout.OfChar UTF16 = ValueLayout.JAVA_CHAR_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN);

    private StringRecord() {
    }

    /** The original's hash of a string (0 for the empty string), with 64-bit wrap-around. */
    public static long hash(String value) {
        if (value.isEmpty()) {
            return 0L;
        }
        long h = HASH_SEED;
        for (int i = 0; i < value.length(); i++) {
            h = (h + value.charAt(i)) * HASH_FACTOR;
        }
        return h;
    }

    /**
     * Validates a name or string value: at most 64 UTF-16 code units and no unpaired surrogates.
     *
     * @return the value, or {@code ""} for {@code null}
     * @throws IllegalArgumentException if the value is invalid
     */
    public static String validate(String value) {
        if (value == null) {
            return "";
        }
        if (value.length() > MAX_UNITS) {
            throw new IllegalArgumentException("string longer than " + MAX_UNITS + " UTF-16 code units ("
                    + value.length() + "): " + value);
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (Character.isHighSurrogate(c)) {
                if (i + 1 >= value.length() || !Character.isLowSurrogate(value.charAt(i + 1))) {
                    throw new IllegalArgumentException("unpaired surrogate at index " + i);
                }
                i++;
            } else if (Character.isLowSurrogate(c)) {
                throw new IllegalArgumentException("unpaired surrogate at index " + i);
            }
        }
        return value;
    }

    /**
     * Writes a validated string. Only the used payload bytes are written; the rest of the payload
     * is left as it was, like the original does.
     */
    public static void encode(MemorySegment segment, long offset, String value) {
        int units = value.length();
        segment.set(ValueLayout.JAVA_BYTE, offset, (byte) (units * 2));
        segment.set(U64, offset + HASH_OFFSET, hash(value));
        for (int i = 0; i < units; i++) {
            segment.set(UTF16, offset + PAYLOAD_OFFSET + 2L * i, value.charAt(i));
        }
    }

    /** Reads a string record; never returns {@code null}. */
    public static String decode(MemorySegment segment, long offset) {
        int length = Math.min(MAX_BYTES, Byte.toUnsignedInt(segment.get(ValueLayout.JAVA_BYTE, offset)));
        if (length == 0) {
            return "";
        }
        int units = length / 2;
        char[] chars = new char[units + (length & 1)];
        for (int i = 0; i < units; i++) {
            chars[i] = segment.get(UTF16, offset + PAYLOAD_OFFSET + 2L * i);
        }
        if ((length & 1) != 0) {
            // .NET's Encoding.Unicode decodes a trailing odd byte as the replacement character.
            chars[units] = '�';
        }
        return new String(chars);
    }

    /** Whether the record at {@code offset} holds exactly {@code value}, without allocating. */
    public static boolean matches(MemorySegment segment, long offset, String value) {
        int length = Math.min(MAX_BYTES, Byte.toUnsignedInt(segment.get(ValueLayout.JAVA_BYTE, offset)));
        if ((length & 1) != 0 || length / 2 != value.length()) {
            return false;
        }
        for (int i = 0; i < value.length(); i++) {
            if (segment.get(UTF16, offset + PAYLOAD_OFFSET + 2L * i) != value.charAt(i)) {
                return false;
            }
        }
        return true;
    }
}
