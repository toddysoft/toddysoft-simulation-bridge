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

package com.toddysoft.factoryio.bridge.config;

import com.toddysoft.factoryio.bridge.model.Config;
import com.toddysoft.factoryio.bridge.model.MappingConfig;
import com.toddysoft.factoryio.bridge.model.Role;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConfigStoreTest {

    /** The example of contracts/config-format.md. */
    static final String EXAMPLE = """
        {
          "version": 1,
          "paused": false,
          "connections": [
            {"id": "c-scene", "name": "Scene", "role": "scene",
             "connectionString": "factory-io-web://localhost", "pollIntervalMs": 17,
             "runStateTag": "INPUT/BIT/496"},
            {"id": "c-s7", "name": "Filling S7-1500", "role": "plc",
             "connectionString": "s7://192.168.0.10", "pollIntervalMs": 50},
            {"id": "c-s7b", "name": "Sorting S7-1200", "role": "plc",
             "connectionString": "s7://192.168.0.11", "pollIntervalMs": 50}
          ],
          "tags": [
            {"connectionId": "c-s7", "address": "%DB1.DBD0:REAL"}
          ],
          "mappings": [
            {"id": "m1", "source": {"connectionId": "c-scene", "address": "INPUT/FLOAT/0"},
             "target": {"connectionId": "c-s7", "address": "%DB1.DBD0:REAL"}, "enabled": true},
            {"id": "m2", "source": {"connectionId": "c-s7", "address": "%DB1.DBW4:INT"},
             "target": {"connectionId": "c-scene", "address": "OUTPUT/FLOAT/0"}, "enabled": true,
             "transformation": {"scale": {"in1": 0, "out1": 0, "in2": 27648, "out2": 10},
                                "limits": {"min": 0, "max": 10}}},
            {"id": "m4", "source": {"connectionId": "c-scene", "address": "INPUT/FLOAT/1"},
             "target": {"connectionId": "c-s7", "address": "%DB1.DBW6:INT"}, "enabled": true,
             "transformation": {"scale": {"in1": 0, "out1": 0, "in2": 10, "out2": 27648}, "round": true}},
            {"id": "m3", "source": {"connectionId": "c-s7", "address": "%Q0.0:BOOL"},
             "target": {"connectionId": "c-s7b", "address": "%I0.0:BOOL"}, "enabled": true,
             "transformation": {"expression": "not x"}}
          ]
        }
        """;

    @TempDir
    Path dir;

    @Test
    void readsTheContractExample() throws Exception {
        Files.writeString(dir.resolve("config.json"), EXAMPLE);
        Config config = new ConfigStore(dir).load().orElseThrow();
        assertEquals(3, config.connections().size());
        assertEquals(Role.SCENE, config.connections().getFirst().role());
        assertEquals("INPUT/BIT/496", config.connections().getFirst().runStateTag());
        assertEquals(4, config.mappings().size());
        MappingConfig m2 = config.mappings().get(1);
        assertEquals(27648.0, m2.transformation().scale().in2());
        assertEquals(10.0, m2.transformation().limits().max());
        assertTrue(config.mappings().get(2).transformation().round());
        assertEquals("not x", config.mappings().get(3).transformation().expression());
    }

    @Test
    void roundTrip() throws Exception {
        Files.writeString(dir.resolve("config.json"), EXAMPLE);
        ConfigStore store = new ConfigStore(dir);
        Config config = store.load().orElseThrow();
        store.save(config);
        assertEquals(config, store.load().orElseThrow());
    }

    @Test
    void missingFileMeansNoConfiguration() throws Exception {
        assertTrue(new ConfigStore(dir).load().isEmpty());
    }

    @Test
    void unknownFieldIsAnErrorWithItsLocation() throws IOException {
        Files.writeString(dir.resolve("config.json"), EXAMPLE.replace("\"paused\": false,", "\"paused\": false,\n  \"colour\": 1,"));
        ConfigException e = assertThrows(ConfigException.class, () -> new ConfigStore(dir).load());
        assertTrue(e.getMessage().contains("colour"), e.getMessage());
        assertTrue(e.getMessage().contains("line 4"), e.getMessage());
    }

    @Test
    void newerVersionIsRefused() throws IOException {
        Files.writeString(dir.resolve("config.json"), EXAMPLE.replace("\"version\": 1", "\"version\": 2"));
        ConfigException e = assertThrows(ConfigException.class, () -> new ConfigStore(dir).load());
        assertTrue(e.getMessage().contains("version 2"), e.getMessage());
    }

    @Test
    void damagedFileIsReportedAndNotOverwritten() throws IOException {
        Path file = dir.resolve("config.json");
        Files.writeString(file, "{ \"version\": 1, \"connections\": [ ");
        ConfigStore store = new ConfigStore(dir);
        ConfigException e = assertThrows(ConfigException.class, store::load);
        assertTrue(e.getMessage().contains("line"), e.getMessage());
        assertThrows(ConfigException.class, () -> store.save(Config.empty()), "a damaged file is never overwritten");
        assertEquals("{ \"version\": 1, \"connections\": [ ", Files.readString(file));
    }

    @Test
    void writesAreAtomic() throws Exception {
        Files.writeString(dir.resolve("config.json"), EXAMPLE);
        ConfigStore store = new ConfigStore(dir);
        Config original = store.load().orElseThrow();
        store.beforeReplace(() -> {
            throw new IllegalStateException("simulated crash");
        });
        assertThrows(IllegalStateException.class, () -> store.save(Config.empty()));
        store.beforeReplace(null);
        assertEquals(original, new ConfigStore(dir).load().orElseThrow(), "the old file is intact");
        try (var files = Files.list(dir)) {
            assertEquals(1, files.count(), "no temporary file left behind");
        }
    }

    @Test
    void filesAreOwnerOnlyOnPosix() throws Exception {
        if (!FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) {
            return;
        }
        new ConfigStore(dir).save(Config.empty());
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(dir.resolve("config.json"))));
        new SettingsStore(dir).save(Settings.defaults());
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(dir.resolve("settings.json"))));
    }

    @Test
    void settingsDefaults() throws Exception {
        Settings settings = new SettingsStore(dir).load();
        assertEquals(8085, settings.http().port());
        assertEquals("127.0.0.1", settings.http().bind());
        assertFalse(settings.remote().enabled());
        assertFalse(settings.remote().allowHttp());
        assertEquals("PKCS12", settings.tls().keyStoreType());
        assertEquals(480, settings.auth().sessionTimeoutMinutes());
        assertFalse(Files.exists(dir.resolve("settings.json")), "defaults are not written by reading");
    }
}
