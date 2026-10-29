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

import org.apache.plc4x.java.api.PlcConnection;
import org.apache.plc4x.java.api.PlcDriverManager;
import org.apache.plc4x.java.api.exceptions.PlcConnectionException;
import org.apache.plc4x.java.api.messages.PlcBrowseItem;
import org.apache.plc4x.java.api.messages.PlcBrowseResponse;
import org.apache.plc4x.java.api.types.PlcResponseCode;

import java.io.PrintStream;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/**
 * Checks on one machine whether the two Factory I/O drivers see the running scene the same way:
 * compares their tag lists, optionally writes a test value through each and checks it through the
 * other, and times the Web API (see the module README).
 *
 * <p>Uses only the PLC4X API; the drivers are found by PLC4X's driver manager.
 */
public final class Probe {

    static final String SHM = "factory-io-shm://localhost";

    /** Opens connections by connection string (PLC4X's driver manager, or a test's stand-in). */
    @FunctionalInterface
    interface Opener {
        PlcConnection open(String connectionString) throws PlcConnectionException;
    }

    /**
     * Where the probe runs.
     *
     * @param opener       opens connections
     * @param shmSupported whether shared memory can exist here (Windows)
     */
    record Environment(Opener opener, boolean shmSupported) {

        static Environment real() {
            return new Environment(url -> PlcDriverManager.getDefault().getConnectionFactory().getConnection(url),
                System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows"));
        }
    }

    private Probe() {
    }

    public static void main(String[] args) {
        System.exit(run(args, System.out, Environment.real()));
    }

    /** Runs the probe; returns the exit code (0 ran, 1 error, 2 usage error). */
    static int run(String[] args, PrintStream out, Environment environment) {
        Options options;
        try {
            options = Options.parse(args);
        } catch (Options.UsageException e) {
            out.println("error: " + e.getMessage());
            out.println();
            out.print(Options.usage());
            return 2;
        }
        if (options.help()) {
            out.print(Options.usage());
            return 0;
        }
        PlcConnection web = null;
        PlcConnection shm = null;
        try {
            out.println("Factory I/O probe");
            out.println();
            out.println("Connections");
            web = connect(environment, options.web(), "web", out);
            if (options.noShm()) {
                out.println("  shm: skipped (--no-shm)");
            } else if (!environment.shmSupported()) {
                out.println("  shm: skipped (not Windows: " + System.getProperty("os.name") + ")");
            } else {
                shm = connect(environment, SHM, "shm", out);
            }
            if (web == null && shm == null) {
                out.println("error: no driver could connect, nothing to probe");
                return 1;
            }

            out.println();
            List<Compare.TagRow> webTags = web == null ? List.of() : tags(web, "web", out);
            List<Compare.TagRow> shmTags = shm == null ? List.of() : tags(shm, "shm", out);
            Compare.compare(webTags, shmTags).print(out);

            if (options.writeTest() != null) {
                out.println();
                if (web == null) {
                    out.println("Write test: skipped (the Web API is not connected)");
                } else {
                    boolean ok = new WriteTest(Duration.ofSeconds(2)).run(web, shm, options.writeTest(), out);
                    out.println("  result: " + (ok ? "ok" : "FAILED"));
                }
            }

            out.println();
            if (web == null) {
                out.println("Timing (Web API): skipped (not connected)");
            } else {
                Timing.run(web, options.timing(), webTags.stream().map(Compare.TagRow::address).toList(),
                    options.writeTest(), out);
            }
            return 0;
        } catch (Options.UsageException e) {
            out.println("error: " + e.getMessage());
            return 2;
        } catch (Exception e) {
            out.println("error: " + e);
            return 1;
        } finally {
            close(web);
            close(shm);
        }
    }

    private static PlcConnection connect(Environment environment, String url, String label, PrintStream out) {
        try {
            PlcConnection connection = environment.opener().open(url);
            out.println("  " + label + ": connected (" + url + ")");
            return connection;
        } catch (PlcConnectionException | RuntimeException e) {
            out.println("  " + label + ": cannot connect: " + e.getMessage());
            return null;
        }
    }

    private static List<Compare.TagRow> tags(PlcConnection connection, String label, PrintStream out) throws Exception {
        PlcBrowseResponse response = connection.browseRequestBuilder().addQuery("all", "*").build().execute()
            .get(10, TimeUnit.SECONDS);
        if (response.getResponseCode("all") != PlcResponseCode.OK) {
            out.println("  " + label + ": browse failed (" + response.getResponseCode("all") + ")");
            return List.of();
        }
        List<Compare.TagRow> rows = new ArrayList<>();
        for (PlcBrowseItem item : response.getValues("all")) {
            rows.add(new Compare.TagRow(item.getTag().getAddressString(), item.getName()));
        }
        return rows;
    }

    private static void close(PlcConnection connection) {
        if (connection != null) {
            try {
                connection.close();
            } catch (Exception ignored) {
                // Nothing left to do for the probe.
            }
        }
    }
}
