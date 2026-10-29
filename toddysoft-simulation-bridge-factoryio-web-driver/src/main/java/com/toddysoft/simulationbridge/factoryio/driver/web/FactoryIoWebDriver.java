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

package com.toddysoft.simulationbridge.factoryio.driver.web;

import com.toddysoft.simulationbridge.factoryio.driver.web.config.FactoryIoWebConfiguration;
import com.toddysoft.simulationbridge.factoryio.driver.web.connection.FactoryIoWebConnection;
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

import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;

/**
 * PLC4X driver for Factory I/O's Web API, protocol code {@code factory-io-web}.
 *
 * <p>Connection strings: {@code factory-io-web://<host>[:<port>][?params]} (HTTP, same as
 * {@code factory-io-web:http://...}) and {@code factory-io-web:https://<host>[:<port>]} (HTTPS, for a
 * TLS proxy in front of Factory I/O). The default port is 7410. Plain HTTP is accepted for loopback
 * hosts only ({@code localhost}, {@code 127.0.0.0/8}, {@code ::1}, or a name resolving only to those);
 * any other host needs {@code allow-insecure=true}, because Factory I/O's Web API has neither
 * encryption nor authentication. {@link PlcAuthentication} is rejected for the same reason.
 *
 * <p>The connection is opened (and the tag list read) by {@link PlcConnection#connect()}, which
 * PLC4X's driver manager calls.
 */
public class FactoryIoWebDriver extends DriverBase {

    public static final String PROTOCOL_CODE = "factory-io-web";
    public static final int DEFAULT_PORT = 7410;

    @Override
    public String getProtocolCode() {
        return PROTOCOL_CODE;
    }

    @Override
    public String getProtocolName() {
        return "Factory I/O (Web API)";
    }

    @Override
    protected Class<? extends Configuration> getConfigurationClass() {
        return FactoryIoWebConfiguration.class;
    }

    @Override
    public Optional<String> getDefaultTransportCode() {
        return Optional.of("http");
    }

    @Override
    public List<String> getSupportedTransportCodes() {
        return List.of("http", "https");
    }

    @Override
    public Set<Integer> defaultPorts(String transportCode) {
        return Set.of(DEFAULT_PORT);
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

    /**
     * Parses the connection string and checks it; nothing is sent until {@link PlcConnection#connect()}.
     *
     * @throws PlcConnectionException for a malformed string, an unsupported transport, authentication,
     *                                or plain HTTP to a remote host without {@code allow-insecure=true}
     */
    @Override
    public PlcConnection getConnection(String connectionString, PlcAuthentication authentication)
        throws PlcConnectionException {
        if (authentication != null) {
            throw new PlcConnectionException("factory-io-web: Factory I/O's Web API has no authentication; "
                + "connect without credentials");
        }
        Matcher matcher = connectionString == null ? null : URI_PATTERN.matcher(connectionString);
        if (matcher == null || !matcher.matches()) {
            throw new PlcConnectionException("factory-io-web: connection string must look like "
                + "factory-io-web://<host>[:<port>][?params] or factory-io-web:https://<host>[:<port>][?params]");
        }
        if (!PROTOCOL_CODE.equals(matcher.group("protocolCode"))) {
            throw new PlcConnectionException("This driver is not suited to handle this connection string");
        }
        String transportCode = Optional.ofNullable(matcher.group("transportCode")).orElse("http");
        if (!getSupportedTransportCodes().contains(transportCode)) {
            throw new PlcConnectionException("factory-io-web: transport '" + transportCode
                + "' is not supported; use http (default) or https");
        }
        String paramString = matcher.group("paramString");
        URI baseUri = baseUri(transportCode, matcher.group("transportConfig"));

        ConfigurationFactory factory = new ConfigurationFactory();
        FactoryIoWebConfiguration configuration;
        AuditLogConfiguration auditLogConfiguration;
        try {
            configuration = factory.createConfiguration(FactoryIoWebConfiguration.class, paramString);
            auditLogConfiguration = factory.createPrefixedConfiguration(AuditLogConfiguration.class, "log", paramString);
        } catch (IllegalArgumentException e) {
            throw new PlcConnectionException("factory-io-web: invalid parameter: " + e.getMessage(), e);
        }
        UnknownParameterReporter.report(PROTOCOL_CODE, paramString, transportCode,
            FactoryIoWebConfiguration.class, null);

        boolean insecureRemote = false;
        if ("http".equals(transportCode) && !isLoopback(baseUri.getHost())) {
            if (!configuration.isAllowInsecure()) {
                throw new PlcConnectionException("factory-io-web: refusing plain HTTP to " + baseUri.getHost()
                    + ": Factory I/O's Web API has no authentication and HTTP is unencrypted, so anyone on the "
                    + "network could read and change the scene. Connect on the Factory I/O machine "
                    + "(factory-io-web://localhost), use https through a TLS proxy (factory-io-web:https://"
                    + baseUri.getAuthority() + "), or accept the risk with ?allow-insecure=true");
            }
            insecureRemote = true;
        }

        AuditLog auditLog = AuditLog.builder()
            .withSource(PROTOCOL_CODE)
            .withConfiguration(auditLogConfiguration)
            .build();
        return new FactoryIoWebConnection(configuration, baseUri, insecureRemote, auditLog);
    }

    private static URI baseUri(String scheme, String transportConfig) throws PlcConnectionException {
        try {
            URI parsed = new URI(scheme + "://" + transportConfig);
            String host = parsed.getHost();
            if (host == null || host.isEmpty() || parsed.getUserInfo() != null
                || (parsed.getRawPath() != null && !parsed.getRawPath().isEmpty())) {
                throw new PlcConnectionException("factory-io-web: expected <host>[:<port>] after '//', got '"
                    + transportConfig + "'");
            }
            int port = parsed.getPort() == -1 ? DEFAULT_PORT : parsed.getPort();
            return new URI(scheme, null, host, port, null, null, null);
        } catch (URISyntaxException e) {
            throw new PlcConnectionException("factory-io-web: invalid host '" + transportConfig + "': "
                + e.getMessage(), e);
        }
    }

    /**
     * Loopback means {@code localhost}, a literal loopback address, or a name whose addresses are all
     * loopback addresses (resolved here, once).
     */
    static boolean isLoopback(String host) throws PlcConnectionException {
        String bare = host.startsWith("[") && host.endsWith("]") ? host.substring(1, host.length() - 1) : host;
        if (bare.equalsIgnoreCase("localhost")) {
            return true;
        }
        try {
            InetAddress[] addresses = InetAddress.getAllByName(bare);
            for (InetAddress address : addresses) {
                if (!address.isLoopbackAddress()) {
                    return false;
                }
            }
            return addresses.length > 0;
        } catch (UnknownHostException e) {
            throw new PlcConnectionException("factory-io-web: cannot resolve host " + bare, e);
        }
    }

    /** Not used: {@link #getConnection(String, PlcAuthentication)} builds the connection without a transport. */
    @Override
    protected ConnectionBase<?> getConnection(Configuration configuration, TransportInstance<?> transportInstance,
                                              AuditLog auditLog) {
        throw new UnsupportedOperationException("factory-io-web does not use a PLC4X transport");
    }

    @Override
    public FactoryIoTag prepareTag(String tagAddress) {
        return FactoryIoTag.of(tagAddress);
    }
}
