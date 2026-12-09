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

package com.toddysoft.simulationbridge.web;

import com.toddysoft.simulationbridge.BridgeCommands;
import com.toddysoft.simulationbridge.config.SettingsStore;
import com.toddysoft.simulationbridge.factoryio.driver.web.LogCapture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The password of the one account: PBKDF2 hash, verification, the set-password command. */
class PasswordsTest {

    @TempDir
    Path dir;

    @Test
    void hashFormatAndVerification() {
        String hash = Passwords.hash("correct horse".toCharArray());
        assertTrue(hash.matches("pbkdf2-sha256\\$600000\\$[A-Za-z0-9+/]+=*\\$[A-Za-z0-9+/]+=*"), hash);
        assertNotEquals(hash, Passwords.hash("correct horse".toCharArray()), "salted");
        assertTrue(Passwords.verify("correct horse".toCharArray(), hash));
        assertFalse(Passwords.verify("correct hors".toCharArray(), hash));
        assertFalse(Passwords.verify("correct horse".toCharArray(), "pbkdf2-sha256$600000$AAAA$AAAA"));
        assertFalse(Passwords.verify("x".toCharArray(), "garbage"));
        assertFalse(Passwords.verify("x".toCharArray(), null));
    }

    @Test
    void setPasswordWritesOnlyTheHash() throws Exception {
        String output;
        int exit;
        try (LogCapture log = LogCapture.start()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            exit = BridgeCommands.setPassword(dir, new ByteArrayInputStream("s3cret-pass\ns3cret-pass\n"
                .getBytes(StandardCharsets.UTF_8)), new PrintStream(out, true, StandardCharsets.UTF_8));
            output = out.toString(StandardCharsets.UTF_8) + log.text();
        }
        assertEquals(0, exit, output);
        assertFalse(output.contains("s3cret-pass"), output);
        String settings = Files.readString(dir.resolve(SettingsStore.FILE_NAME));
        assertFalse(settings.contains("s3cret-pass"), settings);
        String hash = new SettingsStore(dir).load().auth().passwordHash();
        assertTrue(Passwords.verify("s3cret-pass".toCharArray(), hash));
    }

    @Test
    void setPasswordRefusesMismatchAndShortPasswords() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        assertEquals(1, BridgeCommands.setPassword(dir, new ByteArrayInputStream("first-pass\nother-pass\n"
            .getBytes(StandardCharsets.UTF_8)), new PrintStream(out, true, StandardCharsets.UTF_8)));
        assertTrue(out.toString(StandardCharsets.UTF_8).contains("do not match"), out.toString(StandardCharsets.UTF_8));
        assertEquals(1, BridgeCommands.setPassword(dir, new ByteArrayInputStream("short\nshort\n"
            .getBytes(StandardCharsets.UTF_8)), new PrintStream(out, true, StandardCharsets.UTF_8)));
        assertTrue(out.toString(StandardCharsets.UTF_8).contains("at least"), out.toString(StandardCharsets.UTF_8));
        assertFalse(Files.exists(dir.resolve(SettingsStore.FILE_NAME)));
    }
}
