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
package com.toddysoft.factoryio.bridge;

import com.toddysoft.factoryio.bridge.config.ConfigException;
import com.toddysoft.factoryio.bridge.config.SettingsStore;
import com.toddysoft.factoryio.bridge.web.Passwords;

import java.io.BufferedReader;
import java.io.Console;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

/** The {@code set-password} command: asks for the password twice and stores only its hash. */
public final class BridgeCommands {

    static final int MIN_LENGTH = 8;

    private BridgeCommands() {
    }

    /** On a console the input is not echoed; without one (a pipe) the password is read from standard input. */
    static int setPassword(Path dataDir) {
        Console console = System.console();
        if (console == null) {
            return setPassword(dataDir, System.in, System.err);
        }
        char[] first = console.readPassword("New password: ");
        char[] second = console.readPassword("Repeat it: ");
        return store(dataDir, first, second, System.err);
    }

    /** Reads the password and its repetition as two lines; messages go to {@code out}. */
    public static int setPassword(Path dataDir, InputStream in, PrintStream out) {
        BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        try {
            String first = reader.readLine();
            String second = reader.readLine();
            return store(dataDir, first == null ? null : first.toCharArray(), second == null ? null : second.toCharArray(), out);
        } catch (IOException e) {
            out.println("error: cannot read the password: " + e.getMessage());
            return 1;
        }
    }

    private static int store(Path dataDir, char[] first, char[] second, PrintStream out) {
        try {
            if (first == null || second == null) {
                out.println("error: no password given");
                return 1;
            }
            if (!Arrays.equals(first, second)) {
                out.println("error: the passwords do not match; nothing was changed");
                return 1;
            }
            if (first.length < MIN_LENGTH) {
                out.println("error: the password needs at least " + MIN_LENGTH + " characters; nothing was changed");
                return 1;
            }
            Files.createDirectories(dataDir);
            SettingsStore store = new SettingsStore(dataDir);
            store.save(store.load().withPasswordHash(Passwords.hash(first)));
            out.println("password set in " + dataDir.resolve(SettingsStore.FILE_NAME)
                + "; a running bridge ends all sessions and uses it from the next login");
            return 0;
        } catch (IOException | ConfigException e) {
            out.println("error: " + e.getMessage());
            return 1;
        } finally {
            if (first != null) {
                Arrays.fill(first, '\0');
            }
            if (second != null) {
                Arrays.fill(second, '\0');
            }
        }
    }
}
