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
import org.apache.plc4x.java.api.messages.PlcBrowseItem;
import org.apache.plc4x.java.api.messages.PlcBrowseResponse;
import org.apache.plc4x.java.api.messages.PlcReadResponse;
import org.apache.plc4x.java.api.messages.PlcWriteResponse;
import org.apache.plc4x.java.api.types.PlcResponseCode;
import org.apache.plc4x.java.api.value.PlcValue;

import java.io.PrintStream;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

/**
 * Writes a test value through each driver, checks it through the other, and restores the original
 * value (spec user story 6, scenario 2). Only outputs are written.
 */
final class WriteTest {

    private static final long REQUEST_TIMEOUT_SECONDS = 10;

    private final Duration observeTimeout;

    /** @param observeTimeout how long to wait for a written value to show up on the other side */
    WriteTest(Duration observeTimeout) {
        this.observeTimeout = observeTimeout;
    }

    /**
     * Runs the test on {@code address}; with {@code shm == null} the value is checked through the Web
     * API itself.
     *
     * @return whether every step was observed and the original value restored
     * @throws Options.UsageException if the tag is unknown or an input
     */
    boolean run(PlcConnection web, PlcConnection shm, String address, PrintStream out) throws Exception {
        out.println("Write test: " + address);
        PlcBrowseResponse browse = web.browseRequestBuilder().addQuery("t", address).build().execute()
            .get(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        List<PlcBrowseItem> items = browse.getResponseCode("t") == PlcResponseCode.OK ? browse.getValues("t") : List.of();
        if (items.size() != 1) {
            throw new Options.UsageException("--write-test " + address + ": "
                + (items.isEmpty() ? "no such tag in the scene" : "the name is ambiguous, use the address"));
        }
        if (!items.getFirst().isWritable()) {
            throw new Options.UsageException("--write-test " + address + ": is an input; only outputs can be written");
        }

        PlcValue original = read(web, address);
        if (original == null) {
            out.println("  cannot read " + address + " through the Web API");
            return false;
        }
        Object originalValue = original.getObject();
        Object testValue = testValue(original);
        out.println("  original: " + originalValue);
        out.println("  test value: " + testValue);

        boolean ok;
        if (shm == null) {
            ok = step(out, "web -> web", web, web, address, testValue);
            step(null, "restore", web, web, address, originalValue);
        } else {
            ok = step(out, "web -> shm", web, shm, address, testValue);
            step(null, "restore", web, web, address, originalValue);
            ok &= step(out, "shm -> web", shm, web, address, testValue);
            step(null, "restore", shm, shm, address, originalValue);
            write(web, address, originalValue);
        }
        PlcValue now = read(web, address);
        boolean restored = now != null && Objects.equals(now.getObject(), originalValue);
        out.println("  restored: " + (restored ? "ok" : "failed (now " + (now == null ? "unreadable" : now.getObject()) + ")"));
        return ok && restored;
    }

    /** Writes through {@code from} and waits until {@code to} reads the value; prints the outcome. */
    private boolean step(PrintStream out, String label, PlcConnection from, PlcConnection to, String address,
                         Object value) throws Exception {
        PlcResponseCode code = write(from, address, value);
        String outcome;
        boolean ok = false;
        if (code != PlcResponseCode.OK) {
            outcome = "write failed (" + code + ")";
        } else {
            PlcValue seen = observe(to, address, value);
            ok = seen != null && Objects.equals(seen.getObject(), value);
            outcome = ok ? "ok" : "not observed (read " + (seen == null ? "nothing" : seen.getObject()) + " within "
                + observeTimeout.toMillis() + " ms)";
        }
        if (out != null) {
            out.println("  " + label + ": " + outcome);
        }
        return ok;
    }

    private PlcValue observe(PlcConnection connection, String address, Object expected) throws Exception {
        long deadline = System.nanoTime() + observeTimeout.toNanos();
        PlcValue last;
        do {
            last = read(connection, address);
            if (last != null && Objects.equals(last.getObject(), expected)) {
                return last;
            }
            Thread.sleep(20);
        } while (System.nanoTime() < deadline);
        return last;
    }

    private static PlcValue read(PlcConnection connection, String address) throws Exception {
        PlcReadResponse response = connection.readRequestBuilder().addTagAddress("t", address).build().execute()
            .get(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        return response.getResponseCode("t") == PlcResponseCode.OK ? response.getPlcValue("t") : null;
    }

    private static PlcResponseCode write(PlcConnection connection, String address, Object value) throws Exception {
        PlcWriteResponse response = connection.writeRequestBuilder().addTagAddress("t", address, value).build().execute()
            .get(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        return response.getResponseCode("t");
    }

    /** Bits are inverted, ints incremented (decremented at the maximum), floats increased by 1.0. */
    static Object testValue(PlcValue original) {
        Object value = original.getObject();
        if (value instanceof Boolean b) {
            return !b;
        }
        if (value instanceof Integer i) {
            return i == Integer.MAX_VALUE ? i - 1 : i + 1;
        }
        if (value instanceof Float f) {
            return f + 1.0f;
        }
        throw new IllegalArgumentException("unexpected value type " + original.getPlcValueType());
    }
}
