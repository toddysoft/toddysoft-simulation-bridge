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

package com.toddysoft.simulationbridge.engine;

import org.apache.plc4x.java.DefaultPlcDriverManager;
import org.apache.plc4x.java.api.PlcConnection;
import org.apache.plc4x.java.api.exceptions.PlcConnectionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.MalformedURLException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * The installed PLC4X drivers: those on the bridge's class path plus every jar in the drivers
 * directory. Connections are opened only through PLC4X's driver manager, by connection
 * string; the bridge has no driver-specific code. Thread-safe.
 */
public final class Drivers implements AutoCloseable {

    private static final Logger LOGGER = LoggerFactory.getLogger(Drivers.class);

    private final URLClassLoader classLoader;
    private final DefaultPlcDriverManager manager;

    public Drivers(Path driversDir) throws IOException {
        List<URL> jars = new ArrayList<>();
        if (driversDir != null && Files.isDirectory(driversDir)) {
            try (Stream<Path> files = Files.list(driversDir)) {
                for (Path jar : files.filter(f -> f.toString().endsWith(".jar")).sorted().toList()) {
                    jars.add(url(jar));
                }
            }
        }
        classLoader = new URLClassLoader("bridge-drivers", jars.toArray(new URL[0]), Drivers.class.getClassLoader());
        manager = new DefaultPlcDriverManager(classLoader);
        LOGGER.info("drivers: {} ({} jars from {})", protocols(), jars.size(), driversDir);
    }

    private static URL url(Path jar) throws MalformedURLException {
        return jar.toUri().toURL();
    }

    /** Protocol codes of the installed drivers, sorted. */
    public Set<String> protocols() {
        return new TreeSet<>(manager.getProtocolCodes());
    }

    /** Whether a driver for the connection string's protocol is installed. */
    public boolean installed(String connectionString) {
        return manager.getProtocolCodes().contains(protocolOf(connectionString));
    }

    /** The protocol code: everything before the first {@code :}. */
    public static String protocolOf(String connectionString) {
        int colon = connectionString.indexOf(':');
        return colon < 0 ? connectionString : connectionString.substring(0, colon);
    }

    /**
     * Opens (and connects) a connection.
     *
     * @throws DriverMissingException if no driver handles the protocol
     * @throws PlcConnectionException if the driver cannot connect
     */
    public PlcConnection open(String connectionString) throws PlcConnectionException {
        if (!installed(connectionString)) {
            throw new DriverMissingException(protocolOf(connectionString), protocols());
        }
        return manager.getConnectionFactory().getConnection(connectionString);
    }

    @Override
    public void close() throws IOException {
        classLoader.close();
    }
}
