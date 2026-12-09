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

import com.fasterxml.jackson.core.JsonLocation;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.exc.UnrecognizedPropertyException;
import com.toddysoft.simulationbridge.model.Config;
import com.toddysoft.simulationbridge.model.ConfigValidator;
import com.toddysoft.simulationbridge.model.ValidationException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Reads and writes {@code config.json} in the data directory. Writes are
 * atomic; a file that could not be read is never overwritten by {@link #save}, only replaced explicitly
 * by {@link #replaceDamaged}, which keeps a copy. Thread-safe.
 */
public final class ConfigStore {

    private static final Logger LOGGER = LoggerFactory.getLogger(ConfigStore.class);

    public static final String FILE_NAME = "config.json";

    private final Path file;
    private volatile boolean damaged;
    private volatile Runnable beforeReplace;

    public ConfigStore(Path dataDir) {
        this.file = dataDir.resolve(FILE_NAME);
    }

    public Path file() {
        return file;
    }

    /**
     * @return the configuration, or empty if there is no file yet
     * @throws ConfigException if the file cannot be read, parsed or validated; the message gives the location
     */
    public synchronized Optional<Config> load() throws ConfigException {
        byte[] bytes;
        try {
            bytes = Files.readAllBytes(file);
        } catch (NoSuchFileException e) {
            damaged = false;
            return Optional.empty();
        } catch (IOException e) {
            damaged = true;
            throw new ConfigException("cannot read " + file + ": " + e.getMessage(), e);
        }
        try {
            Config config = parse(bytes, file.toString());
            damaged = false;
            return Optional.of(config);
        } catch (ConfigException e) {
            damaged = true;
            throw e;
        }
    }

    /** Parses and validates a configuration document; {@code source} names it in messages. */
    public static Config parse(byte[] bytes, String source) throws ConfigException {
        Config config;
        try {
            config = Json.MAPPER.readValue(bytes, Config.class);
        } catch (UnrecognizedPropertyException e) {
            // Jackson reports the end of the object for records; find the field's own position in the text.
            throw new ConfigException(source + " " + locate(bytes, e.getPropertyName(), e.getLocation())
                + ": unknown field '" + e.getPropertyName() + "'", e);
        } catch (JsonProcessingException e) {
            throw new ConfigException(source + " " + where(e.getLocation()) + ": " + e.getOriginalMessage(), e);
        } catch (IOException e) {
            throw new ConfigException("cannot read " + source + ": " + e.getMessage(), e);
        }
        if (config == null) {
            throw new ConfigException(source + " is empty");
        }
        if (config.version() > Config.VERSION) {
            throw new ConfigException(source + " has version " + config.version()
                + ", newer than this bridge supports (" + Config.VERSION + ")");
        }
        if (config.version() == 1) {
            LOGGER.info("{}: configuration version 1 read as Factory I/O, will be stored as version 2", source);
            config = config.upgraded();
        }
        try {
            ConfigValidator.validate(config);
        } catch (ValidationException e) {
            throw new ConfigException(source + ": " + e.getMessage(), e);
        }
        return config;
    }

    /** Line and column of the first {@code "name":} in the text, else Jackson's location. */
    static String locate(byte[] bytes, String name, JsonLocation fallback) {
        String text = new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"" + java.util.regex.Pattern.quote(name) + "\"\\s*:")
            .matcher(text);
        if (!m.find()) {
            return where(fallback);
        }
        int line = 1;
        int lineStart = 0;
        for (int i = 0; i < m.start(); i++) {
            if (text.charAt(i) == '\n') {
                line++;
                lineStart = i + 1;
            }
        }
        return "line " + line + ", column " + (m.start() - lineStart + 1);
    }

    private static String where(JsonLocation location) {
        return location == null ? "" : "line " + location.getLineNr() + ", column " + location.getColumnNr();
    }

    /**
     * Writes the configuration atomically.
     *
     * @throws ConfigException if the existing file could not be read (it is kept), or writing fails
     */
    public synchronized void save(Config config) throws ConfigException {
        if (damaged) {
            throw new ConfigException(file + " could not be read and is kept as it is; fix it or import a configuration");
        }
        write(config);
    }

    /** Replaces a file that could not be read, keeping it as {@code config.json.damaged-<time>}. */
    public synchronized void replaceDamaged(Config config) throws ConfigException {
        if (damaged && Files.exists(file)) {
            try {
                Files.copy(file, file.resolveSibling(FILE_NAME + ".damaged-"
                    + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))));
            } catch (IOException e) {
                throw new ConfigException("cannot keep a copy of " + file + ": " + e.getMessage(), e);
            }
        }
        write(config);
        damaged = false;
    }

    public boolean isDamaged() {
        return damaged;
    }

    private void write(Config config) throws ConfigException {
        try {
            AtomicFiles.write(file, Json.MAPPER.writeValueAsBytes(config), beforeReplace);
        } catch (IOException e) {
            throw new ConfigException("cannot write " + file + ": " + e.getMessage(), e);
        }
    }

    /** Test hook: runs between writing the temporary file and replacing the old one. */
    void beforeReplace(Runnable hook) {
        this.beforeReplace = hook;
    }
}
