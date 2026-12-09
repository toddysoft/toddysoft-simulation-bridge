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

package com.toddysoft.simulationbridge.factoryio.probe;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OptionsTest {

    @Test
    void defaults() throws Exception {
        Options options = Options.parse(new String[0]);
        assertEquals("factory-io-web://localhost", options.web());
        assertFalse(options.noShm());
        assertNull(options.writeTest());
        assertEquals(50, options.timing());
        assertFalse(options.help());
    }

    @Test
    void allOptions() throws Exception {
        Options options = Options.parse(new String[] {"--web", "factory-io-web://10.211.55.8?allow-insecure=true",
            "--no-shm", "--write-test", "name:Start light", "--timing", "7"});
        assertEquals("factory-io-web://10.211.55.8?allow-insecure=true", options.web());
        assertTrue(options.noShm());
        assertEquals("name:Start light", options.writeTest());
        assertEquals(7, options.timing());
    }

    @Test
    void help() throws Exception {
        assertTrue(Options.parse(new String[] {"--help"}).help());
        assertTrue(Options.usage().contains("--write-test"));
    }

    @Test
    void usageErrors() {
        for (List<String> args : List.of(List.of("--bogus"), List.of("--web"), List.of("--timing", "abc"),
            List.of("--timing", "0"), List.of("--write-test"), List.of("extra"),
            List.of("--write-test", "INPUT/BIT/0"), List.of("--write-test", "input/name:Start"),
            List.of("--web", "factory-io-shm://localhost"))) {
            assertThrows(Options.UsageException.class, () -> Options.parse(args.toArray(new String[0])),
                args.toString());
        }
    }
}
