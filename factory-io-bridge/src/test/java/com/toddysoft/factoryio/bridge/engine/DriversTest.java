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

package com.toddysoft.factoryio.bridge.engine;

import org.apache.plc4x.java.api.exceptions.PlcConnectionException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DriversTest {

    private static final String DRIVER_SOURCE = """
        package jartest;
        public class JarDriver implements org.apache.plc4x.java.api.PlcDriver {
            public String getProtocolCode() { return "jar-test"; }
            public String getProtocolName() { return "Driver from a jar"; }
            public org.apache.plc4x.java.api.PlcConnection getConnection(String url)
                    throws org.apache.plc4x.java.api.exceptions.PlcConnectionException {
                throw new org.apache.plc4x.java.api.exceptions.PlcConnectionException("loaded from drivers/");
            }
            public org.apache.plc4x.java.api.PlcConnection getConnection(String url,
                    org.apache.plc4x.java.api.authentication.PlcAuthentication authentication)
                    throws org.apache.plc4x.java.api.exceptions.PlcConnectionException {
                return getConnection(url);
            }
        }
        """;

    @TempDir
    Path dir;

    /** Compiles a minimal driver and packs it as drivers/jar-test.jar with its service entry. */
    private Path driverJar() throws Exception {
        Path src = dir.resolve("src/jartest");
        Files.createDirectories(src);
        Files.writeString(src.resolve("JarDriver.java"), DRIVER_SOURCE);
        Path classes = dir.resolve("classes");
        Files.createDirectories(classes);
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        int result = compiler.run(null, null, null, "-classpath", System.getProperty("java.class.path"),
            "-d", classes.toString(), src.resolve("JarDriver.java").toString());
        assertEquals(0, result, "compiling the test driver");
        Path drivers = dir.resolve("drivers");
        Files.createDirectories(drivers);
        Path jar = drivers.resolve("jar-test.jar");
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar))) {
            out.putNextEntry(new JarEntry("jartest/JarDriver.class"));
            out.write(Files.readAllBytes(classes.resolve("jartest/JarDriver.class")));
            out.putNextEntry(new JarEntry("META-INF/services/org.apache.plc4x.java.api.PlcDriver"));
            out.write("jartest.JarDriver\n".getBytes(StandardCharsets.UTF_8));
        }
        return drivers;
    }

    @Test
    void findsDriversOnTheClassPathAndInTheDriversDirectory() throws Exception {
        try (Drivers drivers = new Drivers(driverJar())) {
            assertTrue(drivers.protocols().contains("jar-test"), drivers.protocols().toString());
            assertTrue(drivers.protocols().contains("memory"), drivers.protocols().toString());
            assertTrue(drivers.protocols().contains("simulated"), drivers.protocols().toString());
            assertTrue(drivers.protocols().contains("factory-io-web"), drivers.protocols().toString());
            PlcConnectionException e = assertThrows(PlcConnectionException.class, () -> drivers.open("jar-test://x"));
            assertEquals("loaded from drivers/", e.getMessage());
        }
    }

    @Test
    void aMissingDriversDirectoryIsFine() throws Exception {
        try (Drivers drivers = new Drivers(dir.resolve("nothing-here"))) {
            assertFalse(drivers.protocols().contains("jar-test"));
            assertTrue(drivers.protocols().contains("memory"));
        }
    }

    @Test
    void unknownProtocolIsDriverMissingWithTheInstalledList() throws Exception {
        try (Drivers drivers = new Drivers(dir.resolve("none"))) {
            assertFalse(drivers.installed("s7://10.0.0.1"));
            assertTrue(drivers.installed("memory://a"));
            DriverMissingException e = assertThrows(DriverMissingException.class, () -> drivers.open("s7://10.0.0.1"));
            assertEquals("s7", e.protocol());
            assertTrue(e.getMessage().contains("memory"), e.getMessage());
        }
    }

    @Test
    void protocolCodeOfAConnectionString() {
        assertEquals("s7", Drivers.protocolOf("s7://10.0.0.1"));
        assertEquals("factory-io-web", Drivers.protocolOf("factory-io-web:https://host"));
        assertEquals("simulated", Drivers.protocolOf("simulated:plc1"));
    }

}
