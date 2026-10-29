// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** Every Java source file carries the Ms-PL / Real Games attribution header. */
class SourceHeaderTest {

    private static final String HEADER = """
            // Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
            // see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
            // Unofficial port; not affiliated with or endorsed by Real Games.
            """;

    @Test
    void allSourcesHaveTheHeader() throws IOException {
        // Surefire runs in the module directory (toddysoft-simulation-bridge-factoryio-engineio/).
        List<Path> roots = List.of(Path.of("src"), Path.of("..", "toddysoft-simulation-bridge-factoryio-engineio-demos", "src"));
        int checked = 0;
        for (Path root : roots) {
            assertTrue(Files.isDirectory(root), "source tree not found: " + root.toAbsolutePath());
            try (Stream<Path> files = Files.walk(root)) {
                for (Path file : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                    String content = Files.readString(file).replace("\r\n", "\n");
                    assertTrue(content.startsWith(HEADER), "missing licence header: " + file);
                    checked++;
                }
            }
        }
        assertTrue(checked > 40, "suspiciously few sources checked: " + checked);
    }
}
