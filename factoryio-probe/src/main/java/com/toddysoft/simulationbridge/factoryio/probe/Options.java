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

package com.toddysoft.simulationbridge.factoryio.probe;

import java.util.Locale;

/**
 * Command-line options of the probe.
 *
 * @param web       Web API connection string
 * @param noShm     skip the shared-memory driver
 * @param writeTest output tag for the write test, or {@code null} (nothing is written)
 * @param timing    number of timed reads and cycles
 * @param help      print the usage and exit
 */
record Options(String web, boolean noShm, String writeTest, int timing, boolean help) {

    static final String DEFAULT_WEB = "factory-io-web://localhost";
    static final int DEFAULT_TIMING = 50;

    /** A usage error (exit code 2). */
    static final class UsageException extends Exception {
        UsageException(String message) {
            super(message);
        }
    }

    static Options parse(String[] args) throws UsageException {
        String web = DEFAULT_WEB;
        boolean noShm = false;
        String writeTest = null;
        int timing = DEFAULT_TIMING;
        boolean help = false;
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            switch (arg) {
                case "--web" -> {
                    web = value(args, ++i, arg);
                    if (!web.startsWith("factory-io-web:")) {
                        throw new UsageException("--web takes a factory-io-web connection string, not '" + web + "'");
                    }
                }
                case "--no-shm" -> noShm = true;
                case "--write-test" -> {
                    writeTest = value(args, ++i, arg);
                    if (writeTest.toUpperCase(Locale.ROOT).startsWith("INPUT/")) {
                        throw new UsageException("--write-test " + writeTest + ": only outputs can be written");
                    }
                }
                case "--timing" -> {
                    String n = value(args, ++i, arg);
                    try {
                        timing = Integer.parseInt(n);
                    } catch (NumberFormatException e) {
                        throw new UsageException("--timing takes a number, not '" + n + "'");
                    }
                    if (timing < 1) {
                        throw new UsageException("--timing takes a positive number, not " + timing);
                    }
                }
                case "--help", "-h" -> help = true;
                default -> throw new UsageException("unknown argument '" + arg + "'");
            }
        }
        return new Options(web, noShm, writeTest, timing, help);
    }

    private static String value(String[] args, int index, String option) throws UsageException {
        if (index >= args.length) {
            throw new UsageException(option + " needs a value");
        }
        return args[index];
    }

    static String usage() {
        return """
            Usage: java [--enable-native-access=ALL-UNNAMED] -jar toddysoft-simulation-bridge-factoryio-probe.jar [options]

            Compares what the Factory I/O drivers factory-io-web (Web API) and factory-io-shm (shared
            memory) see of the running scene, optionally tests a write through each, and times the Web API.

              --web <connection string>  Web API connection (default factory-io-web://localhost)
              --no-shm                   skip the shared-memory driver (automatic outside Windows)
              --write-test <address>     output tag for the write test, e.g. "name:Start light";
                                         without it nothing is written
              --timing <n>               number of timed reads and write+read cycles (default 50)
              --help                     this text

            Exit codes: 0 the probe ran (even with differences), 1 an error stopped it, 2 usage error.
            """;
    }
}
