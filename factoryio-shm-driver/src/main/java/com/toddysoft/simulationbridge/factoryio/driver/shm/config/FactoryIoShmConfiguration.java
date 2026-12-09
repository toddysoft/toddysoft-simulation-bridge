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

package com.toddysoft.simulationbridge.factoryio.driver.shm.config;

import org.apache.plc4x.java.spi.config.Configuration;
import org.apache.plc4x.java.spi.config.annotations.ConfigurationParameter;
import org.apache.plc4x.java.spi.config.annotations.Description;
import org.apache.plc4x.java.spi.config.annotations.defaults.IntDefaultValue;

/** Connection parameters of the {@code factory-io-shm} driver (e.g. {@code factory-io-shm://localhost?lock-timeout-ms=500}). */
public class FactoryIoShmConfiguration implements Configuration {

    @ConfigurationParameter("lock-timeout-ms")
    @IntDefaultValue(1000)
    @Description("How long one synchronization waits for the Engine I/O mutex, in milliseconds.")
    private int lockTimeoutMs;

    @ConfigurationParameter("polling-interval-ms")
    @IntDefaultValue(17)
    @Description("Poll interval of change-of-state subscriptions, in milliseconds (17 ms = one frame of "
        + "Factory I/O at full speed).")
    private int pollingIntervalMs;

    public int getLockTimeoutMs() {
        return lockTimeoutMs;
    }

    public int getPollingIntervalMs() {
        return pollingIntervalMs;
    }

    @Override
    public String toString() {
        return "FactoryIoShmConfiguration{lock-timeout-ms=" + lockTimeoutMs + ", polling-interval-ms="
            + pollingIntervalMs + '}';
    }
}
