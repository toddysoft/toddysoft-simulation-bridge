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

package com.toddysoft.simulationbridge;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * The product's own name is neutral: Factory I/O's name appears only in code that is specific to
 * Factory I/O, in its drivers' protocol codes, in URLs, and as the plain name of the simulator
 * ("Factory I/O"), never as part of the product's name.
 */
class ProductNameTest {

    /** Identifier forms of the simulator's name: our names must not contain them. */
    private static final Pattern IDENTIFIER = Pattern.compile("(?i)factory[-_]?io");
    /** The product named after the simulator. */
    private static final Pattern BRANDING = Pattern.compile("(?i)bridge for factory i/o|factory i/o bridge");
    /**
     * Allowed inside a line: URLs, the Factory I/O drivers' protocol codes, references to code that
     * exists for Factory I/O only (its modules, packages and classes), and the deprecated launcher name.
     */
    private static final Pattern ALLOWED_IN_LINE = Pattern.compile("https?://\\S+"
        + "|toddysoft-bridge-factory-io(\\.cmd)?\\b"
        + "|factory-io-(web|shm)"
        + "|toddysoft-simulation-bridge-factoryio-[a-z-]+"
        + "|simulationbridge[./]factoryio\\b"
        + "|\\w*FactoryIo\\w*");

    /** Directories that are never published or are build output. */
    private static final Set<String> SKIPPED_DIRECTORIES = Set.of(".git", "target", "specs", ".specify", ".claude",
        ".idea", ".mvn", "bridge-data");

    @Test
    void factoryIoAppearsOnlyWhereItNamesTheSimulator() throws IOException {
        // Surefire runs in the module directory; the repository root is its parent.
        Path root = Path.of("..").toAbsolutePath().normalize();
        assertTrue(Files.isRegularFile(root.resolve("pom.xml")), "repository root not found: " + root);
        List<String> hits = new ArrayList<>();
        int checked = 0;
        for (Path file : files(root)) {
            String path = root.relativize(file).toString().replace('\\', '/');
            if (simulatorSpecific(path)) {
                continue;
            }
            byte[] bytes = Files.readAllBytes(file);
            if (binary(bytes)) {
                continue;
            }
            checked++;
            String[] lines = new String(bytes, StandardCharsets.UTF_8).split("\n", -1);
            for (int i = 0; i < lines.length; i++) {
                String line = lines[i];
                String rest = ALLOWED_IN_LINE.matcher(line).replaceAll("");
                if (IDENTIFIER.matcher(rest).find() || BRANDING.matcher(rest).find()) {
                    hits.add(path + ":" + (i + 1) + ": " + line.strip());
                }
            }
        }
        assertTrue(checked > 100, "suspiciously few files checked: " + checked);
        assertTrue(hits.isEmpty(), "Factory I/O in the product's own names:\n" + String.join("\n", hits));
    }

    /** Code and files that exist for Factory I/O only. */
    private static boolean simulatorSpecific(String path) {
        return path.startsWith("toddysoft-simulation-bridge-factoryio-")
            || path.contains("/scene/factoryio/")
            || path.endsWith("/ProductNameTest.java");
    }

    private static List<Path> files(Path root) throws IOException {
        try (Stream<Path> walk = Files.walk(root)) {
            return walk.filter(Files::isRegularFile)
                .filter(p -> {
                    Path relative = root.relativize(p);
                    for (Path part : relative) {
                        if (SKIPPED_DIRECTORIES.contains(part.toString())) {
                            return false;
                        }
                    }
                    return !relative.startsWith(Path.of("docs", "superpowers"));
                })
                .sorted()
                .toList();
        }
    }

    private static boolean binary(byte[] bytes) {
        int length = Math.min(bytes.length, 8000);
        for (int i = 0; i < length; i++) {
            if (bytes[i] == 0) {
                return true;
            }
        }
        return false;
    }
}
