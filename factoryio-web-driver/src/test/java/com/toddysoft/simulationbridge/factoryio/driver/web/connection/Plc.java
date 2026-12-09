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

package com.toddysoft.simulationbridge.factoryio.driver.web.connection;

import org.apache.plc4x.java.api.PlcConnection;
import org.apache.plc4x.java.api.PlcDriverManager;
import org.apache.plc4x.java.api.messages.PlcReadRequest;
import org.apache.plc4x.java.api.messages.PlcReadResponse;
import org.apache.plc4x.java.api.messages.PlcWriteRequest;
import org.apache.plc4x.java.api.messages.PlcWriteResponse;

import java.util.concurrent.TimeUnit;

/** Small helpers shared by the connection tests (part of the test-jar). */
public final class Plc {

    private Plc() {
    }

    public static PlcConnection open(String connectionString) throws Exception {
        return PlcDriverManager.getDefault().getConnectionFactory().getConnection(connectionString);
    }

    /** Reads the given addresses; the tag names are the addresses themselves. */
    public static PlcReadResponse read(PlcConnection connection, String... addresses) throws Exception {
        PlcReadRequest.Builder builder = connection.readRequestBuilder();
        for (String address : addresses) {
            builder.addTagAddress(address, address);
        }
        return builder.build().execute().get(10, TimeUnit.SECONDS);
    }

    /** Writes address/value pairs; the tag names are the addresses themselves. */
    public static PlcWriteResponse write(PlcConnection connection, Object... addressValuePairs) throws Exception {
        PlcWriteRequest.Builder builder = connection.writeRequestBuilder();
        for (int i = 0; i < addressValuePairs.length; i += 2) {
            String address = (String) addressValuePairs[i];
            builder.addTagAddress(address, address, addressValuePairs[i + 1]);
        }
        return builder.build().execute().get(10, TimeUnit.SECONDS);
    }
}
