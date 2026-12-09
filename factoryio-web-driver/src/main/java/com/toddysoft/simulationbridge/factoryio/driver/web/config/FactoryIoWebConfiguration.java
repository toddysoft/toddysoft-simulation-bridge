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

package com.toddysoft.simulationbridge.factoryio.driver.web.config;

import org.apache.plc4x.java.spi.config.Configuration;
import org.apache.plc4x.java.spi.config.annotations.ConfigurationParameter;
import org.apache.plc4x.java.spi.config.annotations.Description;
import org.apache.plc4x.java.spi.config.annotations.Secret;
import org.apache.plc4x.java.spi.config.annotations.defaults.BooleanDefaultValue;
import org.apache.plc4x.java.spi.config.annotations.defaults.IntDefaultValue;
import org.apache.plc4x.java.spi.config.annotations.defaults.StringDefaultValue;

/**
 * Connection parameters of the {@code factory-io-web} driver, given as query parameters of the
 * connection string (e.g. {@code factory-io-web://10.0.0.5?allow-insecure=true}).
 */
public class FactoryIoWebConfiguration implements Configuration {

    @ConfigurationParameter("request-timeout-ms")
    @IntDefaultValue(2000)
    @Description("Timeout of one HTTP request to Factory I/O, connection set-up included, in milliseconds.")
    private int requestTimeoutMs;

    @ConfigurationParameter("catalogue-refresh-ms")
    @IntDefaultValue(1000)
    @Description("How often the tag list is re-read before a request, in milliseconds; 0 reads it only at "
        + "connect (and when Factory I/O reports unknown tag ids).")
    private int catalogueRefreshMs;

    @ConfigurationParameter("polling-interval-ms")
    @IntDefaultValue(17)
    @Description("Poll interval of change-of-state subscriptions, in milliseconds (17 ms = one frame of "
        + "Factory I/O at full speed).")
    private int pollingIntervalMs;

    @ConfigurationParameter("allow-insecure")
    @BooleanDefaultValue(false)
    @Description("Permit plain HTTP to a host other than this machine. Factory I/O's Web API has no "
        + "authentication, so anyone on the network can then read and change the scene. Logs a warning on "
        + "every connect.")
    private boolean allowInsecure;

    @ConfigurationParameter("tls.verify")
    @BooleanDefaultValue(true)
    @Description("HTTPS only: verify the server certificate and host name. false accepts any certificate "
        + "and logs a warning on every connect.")
    private boolean tlsVerify;

    @ConfigurationParameter("tls.trust-store")
    @Description("HTTPS only: trust store file with the certificate (or its CA) of the TLS proxy in front "
        + "of Factory I/O. Without it the JVM's default trust store is used.")
    private String tlsTrustStore;

    @ConfigurationParameter("tls.trust-store-password")
    @Secret
    @Description("Password of the trust store.")
    private String tlsTrustStorePassword;

    @ConfigurationParameter("tls.trust-store-type")
    @StringDefaultValue("PKCS12")
    @Description("Type of the trust store (PKCS12 or JKS).")
    private String tlsTrustStoreType;

    public int getRequestTimeoutMs() {
        return requestTimeoutMs;
    }

    public int getCatalogueRefreshMs() {
        return catalogueRefreshMs;
    }

    public int getPollingIntervalMs() {
        return pollingIntervalMs;
    }

    public boolean isAllowInsecure() {
        return allowInsecure;
    }

    public boolean isTlsVerify() {
        return tlsVerify;
    }

    public String getTlsTrustStore() {
        return tlsTrustStore;
    }

    public String getTlsTrustStorePassword() {
        return tlsTrustStorePassword;
    }

    public String getTlsTrustStoreType() {
        return tlsTrustStoreType;
    }

    /** All parameters; the trust store password is redacted. */
    @Override
    public String toString() {
        return "FactoryIoWebConfiguration{request-timeout-ms=" + requestTimeoutMs
            + ", catalogue-refresh-ms=" + catalogueRefreshMs
            + ", polling-interval-ms=" + pollingIntervalMs
            + ", allow-insecure=" + allowInsecure
            + ", tls.verify=" + tlsVerify
            + ", tls.trust-store=" + tlsTrustStore
            + ", tls.trust-store-password=" + (tlsTrustStorePassword == null ? "null" : "***")
            + ", tls.trust-store-type=" + tlsTrustStoreType + '}';
    }
}
