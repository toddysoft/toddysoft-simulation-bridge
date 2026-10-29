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

import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * An address of OIP's I/O ({@code %IX0.3}, {@code %QW4}, {@code %ID50}) and the Modbus point(s) OIP's Modbus
 * TCP server serves it at, following OIP's reference ("The PLC polls the simulator"): bits are discrete
 * inputs and coils {@code byte*8+bit}, words are input and holding registers {@code n}, double words the
 * register pair {@code 2n, 2n+1}; point numbers are 0-based protocol addresses. The driver address uses
 * PLC4X's Modbus syntax, whose addresses are 1-based.
 *
 * <p>OIP does not serve bytes ({@code %IB}), 64-bit values ({@code %IL}) or memory ({@code %M}).
 * Immutable and thread-safe.
 *
 * @param sensor {@code %I}: a sensor of the scene, read by the bridge; {@code %Q}: an actuator, written by it
 * @param width  {@code 'X'} bit, {@code 'W'} 16-bit word, {@code 'D'} 32-bit double word
 * @param index  the byte (bits) or word/double-word number
 * @param bit    the bit in the byte (bits only, else 0)
 */
public record OipAddress(boolean sensor, char width, int index, int bit) {

    /** The last Modbus point (protocol addresses are 16 bits). */
    public static final int LAST_POINT = 65535;

    private static final Pattern GRAMMAR = Pattern.compile("%([IQ])(?:X(\\d{1,6})\\.([0-7])|([WD])(\\d{1,6}))");
    private static final Pattern MEMORY = Pattern.compile("%M.*");
    private static final Pattern BYTES = Pattern.compile("%[IQ]B\\d*");
    private static final Pattern LONG = Pattern.compile("%[IQ]L\\d*");

    private static final Set<String> BIT_TYPES = Set.of("BOOL");
    private static final Set<String> WORD_TYPES = Set.of("INT", "UINT", "WORD");
    private static final Set<String> DOUBLE_WORD_TYPES = Set.of("DINT", "UDINT", "DWORD", "REAL");

    /**
     * Parses and normalises an address (case, blanks and leading zeros do not matter).
     *
     * @throws IllegalArgumentException naming why OIP's Modbus server cannot carry it
     */
    public static OipAddress parse(String text) {
        String t = text == null ? "" : text.strip().toUpperCase(Locale.ROOT);
        Matcher m = GRAMMAR.matcher(t);
        if (!m.matches()) {
            throw new IllegalArgumentException(reason(t));
        }
        boolean sensor = m.group(1).equals("I");
        OipAddress address = m.group(2) != null
            ? new OipAddress(sensor, 'X', Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)))
            : new OipAddress(sensor, m.group(4).charAt(0), Integer.parseInt(m.group(5)), 0);
        if (address.firstPoint() + address.pointCount() - 1 > LAST_POINT) {
            throw new IllegalArgumentException(address.text() + " is beyond the last Modbus point (" + LAST_POINT + ")");
        }
        return address;
    }

    private static String reason(String t) {
        if (MEMORY.matcher(t).matches()) {
            return "memory (" + t + ") is not served by OIP's Modbus server";
        }
        if (BYTES.matcher(t).matches()) {
            return "bytes (" + t + ") are not carried over Modbus by OIP";
        }
        if (LONG.matcher(t).matches()) {
            return "64-bit values (" + t + ") are not carried over Modbus by OIP";
        }
        return (t.isEmpty() ? "an empty address" : "'" + t + "'") + " is malformed (expected %IXb.n, %QXb.n, %IWn, "
            + "%QWn, %IDn or %QDn)";
    }

    /** The normalised address. */
    public String text() {
        return "%" + (sensor ? 'I' : 'Q') + width + (width == 'X' ? index + "." + bit : String.valueOf(index));
    }

    /** {@code discrete input}, {@code coil}, {@code input register} or {@code holding register}. */
    public String pointKind() {
        if (width == 'X') {
            return sensor ? "discrete input" : "coil";
        }
        return sensor ? "input register" : "holding register";
    }

    /** The first Modbus point (0-based protocol address). */
    public int firstPoint() {
        return switch (width) {
            case 'X' -> index * 8 + bit;
            case 'W' -> index;
            default -> index * 2;
        };
    }

    /** How many points (registers) the address occupies: 2 for a double word, else 1. */
    public int pointCount() {
        return width == 'D' ? 2 : 1;
    }

    /** Whether the IEC type fits this address's width (BOOL for bits; INT, UINT, WORD; DINT, UDINT, DWORD, REAL). */
    public boolean fits(String type) {
        String t = type == null ? "" : type.toUpperCase(Locale.ROOT);
        return switch (width) {
            case 'X' -> BIT_TYPES.contains(t);
            case 'W' -> WORD_TYPES.contains(t);
            default -> DOUBLE_WORD_TYPES.contains(t);
        };
    }

    /**
     * The address in PLC4X's Modbus syntax, e.g. {@code discrete-input:1}, {@code holding-register:101:REAL}.
     *
     * @throws IllegalArgumentException if the type does not fit the width
     */
    public String driverAddress(String type) {
        if (!fits(type)) {
            throw new IllegalArgumentException("type " + type + " does not fit " + text() + " (" + widthText() + ")");
        }
        String kind = width == 'X' ? (sensor ? "discrete-input" : "coil") : (sensor ? "input-register" : "holding-register");
        int address = firstPoint() + 1;
        return width == 'X' ? kind + ":" + address : kind + ":" + address + ":" + type.toUpperCase(Locale.ROOT);
    }

    private String widthText() {
        return switch (width) {
            case 'X' -> "a bit: BOOL";
            case 'W' -> "a 16-bit word: INT, UINT or WORD";
            default -> "a 32-bit double word: DINT, UDINT, DWORD or REAL";
        };
    }

    /** Whether the two addresses share a register (a word inside a double word of the same area). */
    public boolean overlaps(OipAddress other) {
        if (sensor != other.sensor || width == 'X' || other.width == 'X' || equals(other)) {
            return false;
        }
        int end = firstPoint() + pointCount();
        int otherEnd = other.firstPoint() + other.pointCount();
        return firstPoint() < otherEnd && other.firstPoint() < end;
    }

    @Override
    public String toString() {
        return text();
    }
}
