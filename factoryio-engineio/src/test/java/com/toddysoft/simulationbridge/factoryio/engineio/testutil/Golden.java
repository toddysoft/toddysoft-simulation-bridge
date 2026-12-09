// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio.testutil;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;

/** Reads the golden vectors produced by the original Engine IO.dll (see resources/golden/README.md). */
public final class Golden {

    public record Case(String id, String description, int offset, int length, byte[] bytes) {
        public String text() {
            return new String(bytes, StandardCharsets.US_ASCII);
        }
    }

    private Golden() {
    }

    public static Map<String, Case> load(String file) {
        try (InputStream in = Golden.class.getResourceAsStream("/golden/" + file)) {
            if (in == null) {
                throw new IllegalStateException("missing golden file " + file);
            }
            Map<String, Case> cases = new LinkedHashMap<>();
            for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\n")) {
                if (line.isBlank() || line.startsWith("#")) {
                    continue;
                }
                String[] parts = line.split(" \\| ", 4);
                String[] range = parts[2].split("\\+");
                String payload = parts[3].strip();
                byte[] bytes = payload.matches("[0-9A-F]*")
                        ? HexFormat.of().parseHex(payload)
                        : payload.getBytes(StandardCharsets.US_ASCII);
                cases.put(parts[0], new Case(parts[0], parts[1], Integer.parseInt(range[0]),
                        Integer.parseInt(range[1]), bytes));
            }
            return cases;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
