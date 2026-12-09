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

package com.toddysoft.simulationbridge.factoryio.driver.shm;

import com.toddysoft.simulationbridge.factoryio.driver.shm.config.FactoryIoShmConfiguration;
import com.toddysoft.simulationbridge.factoryio.driver.shm.connection.FactoryIoShmConnection;
import com.toddysoft.simulationbridge.factoryio.driver.web.tag.FactoryIoTag;
import org.apache.plc4x.java.api.PlcConnection;
import org.apache.plc4x.java.api.authentication.PlcAuthentication;
import org.apache.plc4x.java.api.exceptions.PlcConnectionException;
import org.apache.plc4x.java.spi.config.Configuration;
import org.apache.plc4x.java.spi.config.ConfigurationFactory;
import org.apache.plc4x.java.spi.drivers.ConnectionBase;
import org.apache.plc4x.java.spi.drivers.DriverBase;
import org.apache.plc4x.java.spi.drivers.UnknownParameterReporter;
import org.apache.plc4x.java.spi.transports.api.TransportInstance;
import org.apache.plc4x.java.utils.auditlog.api.AuditLog;
import org.apache.plc4x.java.utils.auditlog.api.config.AuditLogConfiguration;

import java.util.regex.Matcher;

/**
 * PLC4X driver for Factory I/O's Engine I/O shared memory, protocol code {@code factory-io-shm}.
 *
 * <p>Connection string: {@code factory-io-shm://localhost[?params]}: the driver reads the shared memory
 * of the Factory I/O running on this Windows machine, in the same session. ({@code localhost} is
 * there because PLC4X's driver manager parses connection strings as URIs, which need a host; any
 * other host is refused.) For a
 * Factory I/O elsewhere (or another operating system) use {@code factory-io-web://<host>}; there is
 * no fallback from one driver to the other. Addresses and response codes are those of the Web API
 * driver; its write modes (force, release, always-on, always-off) answer {@code UNSUPPORTED}.
 *
 * <p>The JVM needs native access for engineio ({@code --enable-native-access=ALL-UNNAMED} on the class
 * path).
 */
public class FactoryIoShmDriver extends DriverBase {

    public static final String PROTOCOL_CODE = "factory-io-shm";

    @Override
    public String getProtocolCode() {
        return PROTOCOL_CODE;
    }

    @Override
    public String getProtocolName() {
        return "Factory I/O (shared memory)";
    }

    @Override
    protected Class<? extends Configuration> getConfigurationClass() {
        return FactoryIoShmConfiguration.class;
    }

    @Override
    protected boolean canRead() {
        return true;
    }

    @Override
    protected boolean canWrite() {
        return true;
    }

    @Override
    protected boolean canSubscribe() {
        return true;
    }

    @Override
    protected boolean canBrowse() {
        return true;
    }

    @Override
    protected boolean canPing() {
        return true;
    }

    @Override
    public PlcConnection getConnection(String connectionString) throws PlcConnectionException {
        return getConnection(connectionString, null);
    }

    @Override
    public PlcConnection getConnection(String connectionString, PlcAuthentication authentication)
        throws PlcConnectionException {
        if (authentication != null) {
            throw new PlcConnectionException("factory-io-shm: Engine I/O shared memory has no authentication");
        }
        Matcher matcher = connectionString == null ? null : URI_PATTERN.matcher(connectionString);
        if (matcher == null || !matcher.matches() || !PROTOCOL_CODE.equals(matcher.group("protocolCode"))) {
            throw new PlcConnectionException("factory-io-shm: connection string must look like "
                + "factory-io-shm://localhost[?params]");
        }
        if (matcher.group("transportCode") != null) {
            throw new PlcConnectionException("factory-io-shm: takes no transport ('" + matcher.group("transportCode")
                + "'); use factory-io-shm://localhost");
        }
        String host = matcher.group("transportConfig");
        if (host != null && !host.isEmpty() && !host.equalsIgnoreCase("localhost")) {
            throw new PlcConnectionException("factory-io-shm: only localhost, not '" + host + "': it reads the shared "
                + "memory of the Factory I/O on this machine. For a Factory I/O on " + host
                + " use the Web API driver: factory-io-web://" + host);
        }
        String paramString = matcher.group("paramString");
        ConfigurationFactory factory = new ConfigurationFactory();
        FactoryIoShmConfiguration configuration;
        AuditLogConfiguration auditLogConfiguration;
        try {
            configuration = factory.createConfiguration(FactoryIoShmConfiguration.class, paramString);
            auditLogConfiguration = factory.createPrefixedConfiguration(AuditLogConfiguration.class, "log", paramString);
        } catch (IllegalArgumentException e) {
            throw new PlcConnectionException("factory-io-shm: invalid parameter: " + e.getMessage(), e);
        }
        UnknownParameterReporter.report(PROTOCOL_CODE, paramString, "shm", FactoryIoShmConfiguration.class, null);
        AuditLog auditLog = AuditLog.builder()
            .withSource(PROTOCOL_CODE)
            .withConfiguration(auditLogConfiguration)
            .build();
        return new FactoryIoShmConnection(configuration, auditLog);
    }

    /** Not used: {@link #getConnection(String, PlcAuthentication)} builds the connection without a transport. */
    @Override
    protected ConnectionBase<?> getConnection(Configuration configuration, TransportInstance<?> transportInstance,
                                              AuditLog auditLog) {
        throw new UnsupportedOperationException("factory-io-shm does not use a PLC4X transport");
    }

    @Override
    public FactoryIoTag prepareTag(String tagAddress) {
        return FactoryIoTag.of(tagAddress);
    }
}
