// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio.demos;

import java.util.Arrays;

/** Entry point of {@code toddysoft-simulation-bridge-factoryio-engineio-demos.jar}: {@code java -jar toddysoft-simulation-bridge-factoryio-engineio-demos.jar <command> [options]}. */
public final class Demos {

    private static final String USAGE = """
            Usage: java -jar toddysoft-simulation-bridge-factoryio-engineio-demos.jar <command> [options]

            Commands (Windows, Factory I/O with driver set to None):
              read     read Diffuse Sensor 1 (inputs bit 0) once           [SDK Read Sample scene]
              write    toggle the roller conveyor (outputs bit 0) 10 times  [SDK Write Sample scene]
              events   print name and value changes until Enter is pressed  [any scene]
              rate     measure update rate, lock timing and exchange period [any running scene]
                         --duration <s>     measurement time (default 30)
                         --interval-us <n>  target poll interval, spin-waited (default 1000)
                         --csv <file>       write every change to a CSV file
                         --top <n>          most frequently changing points to report (default 5)
                         --contention-us <n> lock wait that counts as contended (default 20);
                                            the gaps between contended polls give Factory I/O's
                                            exchange period (use --interval-us 100)
              set <group> <type> <name|address> <value>
                       write one point, then read it back after 200 ms    [any scene]
                         group: input, output, memory
                         type:  bit, byte, short, int, long, float, double, string,
                                datetime (2026-10-23T12:00:00), timespan (PT1.5S)
                         e.g.   set output float "Fill valve" 5.0
              help     show this text
            """;

    private Demos() {
    }

    public static void main(String[] args) {
        System.exit(run(args));
    }

    static int run(String[] args) {
        if (args.length == 0 || args[0].equals("help") || args[0].equals("--help")) {
            System.out.print(USAGE);
            return args.length == 0 ? 2 : 0;
        }
        String[] rest = Arrays.copyOfRange(args, 1, args.length);
        try {
            switch (args[0]) {
                case "read" -> ReadDemo.run();
                case "write" -> WriteDemo.run();
                case "events" -> EventsDemo.run();
                case "rate" -> RateDemo.run(RateDemo.Options.parse(rest));
                case "set" -> SetDemo.run(SetDemo.Command.parse(rest));
                default -> {
                    System.err.println("Unknown command: " + args[0]);
                    System.err.print(USAGE);
                    return 2;
                }
            }
            return 0;
        } catch (IllegalArgumentException e) {
            System.err.println("Error: " + e.getMessage());
            System.err.print(USAGE);
            return 2;
        } catch (Exception e) {
            System.err.println("Error: " + e);
            return 1;
        }
    }
}
