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

import org.apache.plc4x.java.api.types.PlcResponseCode;
import org.slf4j.Logger;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Logs when a tag's read result turns from {@code OK} to an error (WARN) and back (INFO), once per
 * transition. Subscriptions do not report a tag that only fails (PLC4X semantics), so this is where
 * such gaps become visible. One instance per connection; thread-safe.
 */
public final class ResultTransitions {

    private final String driver;
    private final Logger logger;
    private final Map<String, PlcResponseCode> last = new ConcurrentHashMap<>();

    public ResultTransitions(String driver, Logger logger) {
        this.driver = driver;
        this.logger = logger;
    }

    /** Records the result of reading the tag with the given address. */
    public void record(String address, PlcResponseCode code) {
        PlcResponseCode previous = last.put(address, code);
        if (previous == null || previous == code) {
            return;
        }
        if (previous == PlcResponseCode.OK) {
            logger.warn("{}: {} now fails with {}", driver, address, code);
        } else if (code == PlcResponseCode.OK) {
            logger.info("{}: {} is readable again (was {})", driver, address, previous);
        }
    }
}
