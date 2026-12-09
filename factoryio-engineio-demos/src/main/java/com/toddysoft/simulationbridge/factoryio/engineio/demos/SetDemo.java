// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio.demos;

import com.toddysoft.simulationbridge.factoryio.engineio.DataType;
import com.toddysoft.simulationbridge.factoryio.engineio.MemoryBit;
import com.toddysoft.simulationbridge.factoryio.engineio.MemoryByte;
import com.toddysoft.simulationbridge.factoryio.engineio.MemoryDateTime;
import com.toddysoft.simulationbridge.factoryio.engineio.MemoryDouble;
import com.toddysoft.simulationbridge.factoryio.engineio.MemoryFloat;
import com.toddysoft.simulationbridge.factoryio.engineio.MemoryGroup;
import com.toddysoft.simulationbridge.factoryio.engineio.MemoryInt;
import com.toddysoft.simulationbridge.factoryio.engineio.MemoryLong;
import com.toddysoft.simulationbridge.factoryio.engineio.MemoryMap;
import com.toddysoft.simulationbridge.factoryio.engineio.MemoryPoint;
import com.toddysoft.simulationbridge.factoryio.engineio.MemoryShort;
import com.toddysoft.simulationbridge.factoryio.engineio.MemoryString;
import com.toddysoft.simulationbridge.factoryio.engineio.MemoryTimeSpan;
import java.io.PrintStream;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.stream.Collectors;

/**
 * Writes one point, addressed by name or by address, then reads it back after a short pause to show
 * whether Factory I/O kept it. Useful for driving actuators (for example a valve) by hand.
 */
final class SetDemo {

    /** Pause before the read-back, long enough for several Factory I/O steps. */
    private static final long READ_BACK_DELAY_MILLIS = 200;

    /** Parsed arguments: {@code <group> <type> <name|address> <value>}. */
    record Command(MemoryGroup group, DataType type, String target, String value) {

        static Command parse(String[] args) {
            if (args.length != 4) {
                throw new IllegalArgumentException("set needs <group> <type> <name|address> <value>");
            }
            return new Command(parseGroup(args[0]), parseType(args[1]), args[2], args[3]);
        }

        private static MemoryGroup parseGroup(String s) {
            return switch (s.toLowerCase(Locale.ROOT)) {
                case "input", "inputs" -> MemoryGroup.INPUT;
                case "output", "outputs" -> MemoryGroup.OUTPUT;
                case "memory", "memories" -> MemoryGroup.MEMORY;
                default -> throw new IllegalArgumentException("unknown group (input, output, memory): " + s);
            };
        }

        private static DataType parseType(String s) {
            return switch (s.toLowerCase(Locale.ROOT).replace("_", "")) {
                case "bit", "bool" -> DataType.BIT;
                case "byte" -> DataType.BYTE;
                case "short" -> DataType.SHORT;
                case "int" -> DataType.INT;
                case "long" -> DataType.LONG;
                case "float" -> DataType.FLOAT;
                case "double" -> DataType.DOUBLE;
                case "string" -> DataType.STRING;
                case "datetime" -> DataType.DATE_TIME;
                case "timespan" -> DataType.TIME_SPAN;
                default -> throw new IllegalArgumentException("unknown type (bit, byte, short, int, long, float, "
                        + "double, string, datetime, timespan): " + s);
            };
        }
    }

    private SetDemo() {
    }

    static void run(Command command) throws InterruptedException {
        try (MemoryMap map = MemoryMap.open()) {
            set(map, command, System.out, READ_BACK_DELAY_MILLIS);
        }
    }

    /** Runs the command on an open map and prints what it did to {@code out}. */
    static void set(MemoryMap map, Command command, PrintStream out, long readBackDelayMillis)
            throws InterruptedException {
        map.update(); // names and current values
        MemoryPoint point = resolve(map, command);
        Object before = point.value();
        apply(point, command.value());
        map.update(); // writes the new value
        out.printf(Locale.ROOT, "%s: %s -> %s%n", label(point), before, point.value());
        if (command.group() == MemoryGroup.INPUT) {
            out.println("Note: Factory I/O writes the inputs itself and will likely overwrite this value.");
        }
        Thread.sleep(readBackDelayMillis);
        map.update();
        out.printf(Locale.ROOT, "Read back after %d ms: %s%n", readBackDelayMillis, point.value());
    }

    /** A target that parses as an address of the block is an address, anything else a name. */
    private static MemoryPoint resolve(MemoryMap map, Command command) {
        String target = command.target();
        if (target.matches("\\d+")) {
            int address = Integer.parseInt(target);
            if (address >= command.type().count()) {
                throw new IllegalArgumentException("address must be 0-" + (command.type().count() - 1) + ": "
                        + address);
            }
            return map.point(command.group(), command.type(), address);
        }
        return map.point(command.group(), command.type(), target).orElseThrow(() -> {
            String named = map.points(command.group(), command.type()).stream()
                    .filter(MemoryPoint::hasName)
                    .map(p -> p.address() + "=\"" + p.name() + "\"")
                    .collect(Collectors.joining(", "));
            return new IllegalStateException("no " + command.group() + " " + command.type() + " point named \""
                    + target + "\"; named points: " + (named.isEmpty() ? "none" : named));
        });
    }

    private static void apply(MemoryPoint point, String value) {
        try {
            switch (point) {
                case MemoryBit p -> p.set(parseBoolean(value));
                case MemoryByte p -> p.set(Integer.parseInt(value));
                case MemoryShort p -> p.set(Short.parseShort(value));
                case MemoryInt p -> p.set(Integer.parseInt(value));
                case MemoryLong p -> p.set(Long.parseLong(value));
                case MemoryFloat p -> p.set(Float.parseFloat(value));
                case MemoryDouble p -> p.set(Double.parseDouble(value));
                case MemoryString p -> p.set(value);
                case MemoryDateTime p -> p.set(LocalDateTime.parse(value));
                case MemoryTimeSpan p -> p.set(Duration.parse(value));
            }
        } catch (NumberFormatException | DateTimeParseException e) {
            throw new IllegalArgumentException("invalid " + point.type() + " value \"" + value + "\": "
                    + e.getMessage(), e);
        }
    }

    private static boolean parseBoolean(String s) {
        return switch (s.toLowerCase(Locale.ROOT)) {
            case "true", "1", "on" -> true;
            case "false", "0", "off" -> false;
            default -> throw new IllegalArgumentException("bit value must be true/false, 1/0 or on/off: " + s);
        };
    }

    private static String label(MemoryPoint point) {
        return point.group() + " " + point.type() + "(" + point.address() + ")"
                + (point.hasName() ? " " + point.name() : "");
    }
}
