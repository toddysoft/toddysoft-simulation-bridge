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

package com.toddysoft.bridge.factoryio.engine;

import org.apache.plc4x.java.api.exceptions.PlcConnectionException;

import java.util.Set;

/** No installed PLC4X driver handles the connection string's protocol. */
public class DriverMissingException extends PlcConnectionException {

    private final String protocol;

    public DriverMissingException(String protocol, Set<String> installed) {
        super("no driver for protocol '" + protocol + "' is installed; installed: " + String.join(", ", installed)
            + " (add the driver's jars to the drivers directory)");
        this.protocol = protocol;
    }

    public String protocol() {
        return protocol;
    }
}
