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

package com.toddysoft.factoryio.probe;

import org.apache.plc4x.java.api.PlcConnection;
import org.apache.plc4x.java.api.messages.PlcReadRequest;
import org.apache.plc4x.java.api.messages.PlcReadResponse;
import org.apache.plc4x.java.api.messages.PlcWriteRequest;
import org.apache.plc4x.java.api.types.PlcResponseCode;

import java.io.PrintStream;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/** Times full reads and write-plus-read cycles over the Web API (spec user story 6, scenario 3). */
final class Timing {

    /** Median, 99th percentile and maximum in milliseconds. */
    record Stats(double medianMs, double p99Ms, double maxMs) {

        static Stats of(long[] nanos) {
            long[] sorted = nanos.clone();
            Arrays.sort(sorted);
            int n = sorted.length;
            int p99 = Math.max(0, (int) Math.ceil(0.99 * n) - 1);
            return new Stats(sorted[n / 2] / 1e6, sorted[p99] / 1e6, sorted[n - 1] / 1e6);
        }

        String format() {
            return String.format(Locale.ROOT, "median %.2f ms, p99 %.2f ms, max %.2f ms", medianMs, p99Ms, maxMs);
        }
    }

    private Timing() {
    }

    /**
     * Times {@code n} reads of all {@code addresses} in one request and, if {@code writeAddress} is given,
     * {@code n} cycles of writing that tag's original value back plus the same read.
     */
    static void run(PlcConnection web, int n, List<String> addresses, String writeAddress, PrintStream out)
        throws Exception {
        out.println("Timing (Web API)");
        if (addresses.isEmpty()) {
            out.println("  skipped (no tags)");
            return;
        }
        PlcReadRequest read = readAll(web, addresses);
        long[] reads = new long[n];
        for (int i = 0; i < n; i++) {
            long start = System.nanoTime();
            read.execute().get(10, TimeUnit.SECONDS);
            reads[i] = System.nanoTime() - start;
        }
        out.printf(Locale.ROOT, "  read (%d tags) x%d: %s%n", addresses.size(), n, Stats.of(reads).format());

        if (writeAddress == null) {
            out.println("  write+read cycle: skipped (no --write-test tag)");
            return;
        }
        PlcReadResponse original = web.readRequestBuilder().addTagAddress("t", writeAddress).build().execute()
            .get(10, TimeUnit.SECONDS);
        if (original.getResponseCode("t") != PlcResponseCode.OK) {
            out.println("  write+read cycle: skipped (" + writeAddress + ": " + original.getResponseCode("t") + ")");
            return;
        }
        PlcWriteRequest write = web.writeRequestBuilder()
            .addTagAddress("t", writeAddress, original.getPlcValue("t").getObject()).build();
        long[] cycles = new long[n];
        for (int i = 0; i < n; i++) {
            long start = System.nanoTime();
            write.execute().get(10, TimeUnit.SECONDS);
            read.execute().get(10, TimeUnit.SECONDS);
            cycles[i] = System.nanoTime() - start;
        }
        out.printf(Locale.ROOT, "  write+read cycle x%d: %s (writes %s's original value)%n", n,
            Stats.of(cycles).format(), writeAddress);
    }

    private static PlcReadRequest readAll(PlcConnection web, List<String> addresses) {
        PlcReadRequest.Builder builder = web.readRequestBuilder();
        for (int i = 0; i < addresses.size(); i++) {
            builder.addTagAddress("t" + i, addresses.get(i));
        }
        return builder.build();
    }
}
