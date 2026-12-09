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
 * The product's own name is neutral: nothing calls it by its former, Factory I/O-based names (modules,
 * packages, branding). Factory I/O itself is still named wherever the bridge says what it connects to, and
 * its own code, drivers and protocol codes keep "factory-io" in their names.
 */
class ProductNameTest {

    /** The former product names: artifacts and directories, the Java package, the branding. */
    private static final Pattern FORMER_NAME = Pattern.compile("(?i)toddysoft[-_.]?bridge[-_.]?factory[-_.]?io"
        + "|\\bbridge\\.factoryio"
        + "|bridge for factory i/o"
        + "|factory i/o bridge");
    /** Allowed inside a line: URLs and the deprecated launcher kept for existing start scripts. */
    private static final Pattern ALLOWED_IN_LINE = Pattern.compile("https?://\\S+"
        + "|\\btoddysoft-bridge-factory-io(\\.cmd)?(?![-\\w])");

    /** Directories that are never published or are build output. */
    private static final Set<String> SKIPPED_DIRECTORIES = Set.of(".git", "target", "specs", ".specify", ".claude",
        ".idea", ".mvn", "bridge-data");

    @Test
    void noFormerProductNamesAreLeft() throws IOException {
        // Surefire runs in the module directory; the repository root is its parent.
        Path root = Path.of("..").toAbsolutePath().normalize();
        assertTrue(Files.isRegularFile(root.resolve("pom.xml")), "repository root not found: " + root);
        List<String> hits = new ArrayList<>();
        int checked = 0;
        for (Path file : files(root)) {
            String path = root.relativize(file).toString().replace('\\', '/');
            if (path.endsWith("/ProductNameTest.java")) {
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
                if (FORMER_NAME.matcher(rest).find()) {
                    hits.add(path + ":" + (i + 1) + ": " + line.strip());
                }
            }
        }
        assertTrue(checked > 100, "suspiciously few files checked: " + checked);
        assertTrue(hits.isEmpty(), "former product names:\n" + String.join("\n", hits));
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
