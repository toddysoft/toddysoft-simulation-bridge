// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio.testutil;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The names and values the golden harness wrote into elements 0, 1 and the last element of each
 * Inputs block (see resources/golden/blocks.txt). Indexes are type indexes in layout order.
 */
public final class GoldenBlocks {

    public static final Map<String, Golden.Case> BLOCKS = Golden.load("blocks.txt");
    public static final Map<String, Golden.Case> CLEAR = Golden.load("clear.txt");

    public static final String[] TYPE_IDS = {
            "bit", "byte", "short", "int", "long", "float", "double", "string", "datetime", "timespan"};
    public static final String[] NAMES = {"Sensor 0", "Sensor 1", "Last sensor"};
    /** .NET's float.NaN bit pattern. */
    public static final float DOTNET_FLOAT_NAN = Float.intBitsToFloat(0xFFC00000);

    /** Values per type for slots 0, 1 and last; DateTime/TimeSpan as raw ticks. */
    public static final Object[][] VALUES = {
            {true, true, true},
            {255, 1, 128},
            {(short) -32768, (short) 32767, (short) 1234},
            {Integer.MIN_VALUE, Integer.MAX_VALUE, 123_456_789},
            {Long.MIN_VALUE, Long.MAX_VALUE, 1_234_567_890_123L},
            {1.5f, DOTNET_FLOAT_NAN, -0.0f},
            {Math.PI, Double.MAX_VALUE, -1e-300},
            {"hello", cycle(64), "Ünïcødé"},
            {ticks("datetime-0"), ticks("datetime-1"), ticks("datetime-255")},
            {-123_456_789L, Long.MAX_VALUE, 1L},
    };

    private GoldenBlocks() {
    }

    public static int[] addresses(int type) {
        return new int[] {0, 1, TestLayout.COUNTS[type] - 1};
    }

    public static Golden.Case element(int type, int slot) {
        return BLOCKS.get(TYPE_IDS[type] + "-" + addresses(type)[slot]);
    }

    public static Golden.Case cleared(int type, int slot) {
        return CLEAR.get(TYPE_IDS[type] + "-" + addresses(type)[slot]);
    }

    /** The float slot the original never writes (-0.0f over 0.0f is "equal" in .NET). */
    public static boolean originalSkipsValue(int type, int slot) {
        return type == TestLayout.FLOAT && slot == 2;
    }

    public static String cycle(int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) {
            sb.append((char) ('a' + i % 26));
        }
        return sb.toString();
    }

    private static long ticks(String id) {
        Matcher m = Pattern.compile("DateTime ticks (\\d+)").matcher(BLOCKS.get(id).description());
        if (!m.find()) {
            throw new IllegalStateException("no ticks in golden case " + id);
        }
        return Long.parseLong(m.group(1));
    }
}
