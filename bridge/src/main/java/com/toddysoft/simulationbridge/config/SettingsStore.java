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

package com.toddysoft.simulationbridge.config;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.exc.UnrecognizedPropertyException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;

/** Reads and writes {@code settings.json}; a missing file means defaults (nothing is written by reading). */
public final class SettingsStore {

    public static final String FILE_NAME = "settings.json";

    private final Path file;

    public SettingsStore(Path dataDir) {
        this.file = dataDir.resolve(FILE_NAME);
    }

    public synchronized Settings load() throws ConfigException {
        try {
            Settings settings = Json.MAPPER.readValue(Files.readAllBytes(file), Settings.class);
            return settings == null ? Settings.defaults() : settings;
        } catch (NoSuchFileException e) {
            return Settings.defaults();
        } catch (UnrecognizedPropertyException e) {
            throw new ConfigException(file + " line " + e.getLocation().getLineNr() + ": unknown field '"
                + e.getPropertyName() + "'", e);
        } catch (JsonProcessingException e) {
            throw new ConfigException(file + " line " + (e.getLocation() == null ? "?" : e.getLocation().getLineNr())
                + ": " + e.getOriginalMessage(), e);
        } catch (IOException e) {
            throw new ConfigException("cannot read " + file + ": " + e.getMessage(), e);
        }
    }

    public synchronized void save(Settings settings) throws ConfigException {
        try {
            AtomicFiles.write(file, Json.MAPPER.writeValueAsBytes(settings), null);
        } catch (IOException e) {
            throw new ConfigException("cannot write " + file + ": " + e.getMessage(), e);
        }
    }
}
