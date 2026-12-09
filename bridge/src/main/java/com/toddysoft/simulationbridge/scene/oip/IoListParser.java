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

package com.toddysoft.simulationbridge.scene.oip;

import com.toddysoft.simulationbridge.model.RejectedRow;
import com.toddysoft.simulationbridge.model.SceneTag;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads OIP's "Export I/O List (.csv)": the columns {@code Tag}, {@code Address}, {@code Type},
 * {@code Direction}, {@code Modbus point} and {@code Device} in any order (only {@code Address} and
 * {@code Type} are required), separated by comma, semicolon or tab, with RFC 4180 quoting. Lines
 * starting with {@code #} are comments (OIP's export starts with {@code # I/O list - <project>}). Rows
 * the bridge cannot carry are reported with their line, rows whose redundant columns disagree with the
 * address are imported and flagged. Stateless and thread-safe.
 */
public final class IoListParser {

    /** A row that was imported, but whose {@code Modbus point} or {@code Direction} disagrees with its address. */
    public record Flag(int line, String address, String message) {
    }

    /**
     * The imported tags in the file's order, the rows that were not imported, the flagged rows, and the
     * file's {@link #hash(byte[]) hash}.
     */
    public record Result(List<SceneTag> tags, List<RejectedRow> rejected, List<Flag> flagged, String fileHash) {
    }

    private static final List<String> COLUMNS = List.of("tag", "address", "type", "direction", "modbus point", "device");
    private static final char[] SEPARATORS = {',', ';', '\t'};
    private static final Pattern NUMBER = Pattern.compile("\\d+");

    private IoListParser() {
    }

    /** {@code sha256:<hex>} of the file, to notice when it changes. */
    public static String hash(byte[] bytes) {
        try {
            return "sha256:" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * @throws IoListException if the file is empty or lacks the {@code Address} or {@code Type} column
     */
    public static Result parse(byte[] bytes) throws IoListException {
        String text = new String(bytes, StandardCharsets.UTF_8);
        if (text.startsWith("﻿")) {
            text = text.substring(1);
        }
        char separator = separator(text);
        List<Record> records = records(text, separator);
        Record header = records.stream().filter(r -> !r.skipped()).findFirst()
            .orElseThrow(() -> new IoListException("the file is empty"));
        Map<String, Integer> columns = new HashMap<>();
        for (int i = 0; i < header.fields().size(); i++) {
            String name = header.fields().get(i).strip().toLowerCase(Locale.ROOT);
            if (COLUMNS.contains(name)) {
                columns.putIfAbsent(name, i);
            }
        }
        for (String required : List.of("Address", "Type")) {
            if (!columns.containsKey(required.toLowerCase(Locale.ROOT))) {
                throw new IoListException("this is not an OIP I/O list: there is no '" + required + "' column (expected "
                    + "Tag, Address, Type, Direction, Modbus point, Device)");
            }
        }

        List<SceneTag> tags = new ArrayList<>();
        Map<String, Integer> lineOf = new LinkedHashMap<>();
        Map<String, OipAddress> parsed = new HashMap<>();
        List<RejectedRow> rejected = new ArrayList<>();
        List<Flag> flagged = new ArrayList<>();
        for (Record r : records.subList(records.indexOf(header) + 1, records.size())) {
            if (r.skipped()) {
                continue;
            }
            String rawAddress = field(r, columns, "address");
            if (rawAddress.isEmpty()) {
                rejected.add(new RejectedRow(r.line(), r.text(), "no address"));
                continue;
            }
            OipAddress address;
            try {
                address = OipAddress.parse(rawAddress);
            } catch (IllegalArgumentException e) {
                rejected.add(new RejectedRow(r.line(), r.text(), e.getMessage()));
                continue;
            }
            String type = field(r, columns, "type").toUpperCase(Locale.ROOT);
            if (!address.fits(type)) {
                rejected.add(new RejectedRow(r.line(), r.text(), knownType(type)
                    ? "type " + type + " does not fit " + address.text()
                    : "type " + (type.isEmpty() ? "(none)" : type) + " is not carried over Modbus by OIP"));
                continue;
            }
            Integer earlier = lineOf.get(address.text());
            if (earlier != null) {
                rejected.add(new RejectedRow(r.line(), r.text(), "address " + address.text() + " is already used in line "
                    + earlier));
                continue;
            }
            String name = field(r, columns, "tag");
            String device = field(r, columns, "device");
            boolean fromDevice = name.isEmpty() && !device.isEmpty();
            if (name.isEmpty()) {
                name = fromDevice ? device : address.text();
            }
            String direction = address.sensor() ? SceneTag.SENSOR : SceneTag.ACTUATOR;
            String declared = field(r, columns, "direction");
            if (!declared.isEmpty() && !matches(declared, address.sensor())) {
                flagged.add(new Flag(r.line(), address.text(), "direction '" + declared + "' does not match "
                    + address.text() + " (" + (address.sensor() ? "a sensor" : "an actuator") + ")"));
            }
            String point = field(r, columns, "modbus point");
            if (!point.isEmpty() && !pointMatches(point, address)) {
                flagged.add(new Flag(r.line(), address.text(), "Modbus point '" + point + "' does not match "
                    + address.text() + " (" + describe(address) + ")"));
            }
            tags.add(new SceneTag(name, fromDevice, address.text(), type, direction, device.isEmpty() ? null : device,
                r.line(), null, null));
            lineOf.put(address.text(), r.line());
            parsed.put(address.text(), address);
        }
        List<SceneTag> kept = withoutOverlaps(tags, parsed, records, rejected);
        return new Result(kept, List.copyOf(rejected), List.copyOf(flagged), hash(bytes));
    }

    /** Words inside double words of the same area conflict (OIP reports it before Play): both rows go. */
    private static List<SceneTag> withoutOverlaps(List<SceneTag> tags, Map<String, OipAddress> parsed,
                                                  List<Record> records, List<RejectedRow> rejected) {
        Map<String, String> conflicts = new LinkedHashMap<>();
        for (SceneTag a : tags) {
            for (SceneTag b : tags) {
                if (a != b && parsed.get(a.address()).overlaps(parsed.get(b.address()))) {
                    conflicts.putIfAbsent(a.address(), b.address() + " (line " + b.line() + ")");
                }
            }
        }
        if (conflicts.isEmpty()) {
            return List.copyOf(tags);
        }
        Map<Integer, String> textOf = new HashMap<>();
        records.forEach(r -> textOf.put(r.line(), r.text()));
        List<SceneTag> kept = new ArrayList<>();
        for (SceneTag t : tags) {
            String other = conflicts.get(t.address());
            if (other == null) {
                kept.add(t);
            } else {
                rejected.add(new RejectedRow(t.line(), textOf.get(t.line()), t.address() + " overlaps " + other
                    + ": a word inside a double word"));
            }
        }
        rejected.sort(java.util.Comparator.comparingInt(RejectedRow::line));
        return List.copyOf(kept);
    }

    private static boolean knownType(String type) {
        return List.of("BOOL", "INT", "UINT", "WORD", "DINT", "UDINT", "DWORD", "REAL").contains(type);
    }

    /** {@code Input}/{@code Output}, {@code Sensor}/{@code Actuator}, or OIP's {@code PLC input}/{@code PLC output}. */
    private static boolean matches(String direction, boolean sensor) {
        String d = direction.strip().toLowerCase(Locale.ROOT);
        if (d.startsWith("plc ")) {
            d = d.substring(4).strip();
        }
        boolean declaredSensor = d.startsWith("in") || d.startsWith("sensor");
        boolean declaredActuator = d.startsWith("out") || d.startsWith("actuator");
        return sensor ? declaredSensor : declaredActuator;
    }

    /** The {@code Modbus point} column, read loosely: kind words and the point number(s). */
    private static boolean pointMatches(String point, OipAddress address) {
        String p = point.toLowerCase(Locale.ROOT);
        String kind = p.contains("discrete") ? "discrete input" : p.contains("coil") ? "coil"
            : p.contains("holding") ? "holding register" : p.contains("input") ? "input register" : null;
        if (kind == null || !kind.equals(address.pointKind())) {
            return false;
        }
        List<Integer> numbers = new ArrayList<>();
        Matcher m = NUMBER.matcher(p);
        while (m.find()) {
            numbers.add(Integer.parseInt(m.group()));
        }
        int first = address.firstPoint();
        int last = first + address.pointCount() - 1;
        return switch (numbers.size()) {
            case 1 -> numbers.getFirst() == first;
            case 2 -> numbers.get(0) == first && numbers.get(1) == last;
            default -> false;
        };
    }

    private static String describe(OipAddress address) {
        return address.pointCount() == 1 ? address.pointKind() + " " + address.firstPoint()
            : address.pointKind() + "s " + address.firstPoint() + "-" + (address.firstPoint() + 1);
    }

    private static String field(Record r, Map<String, Integer> columns, String column) {
        Integer index = columns.get(column);
        return index == null || index >= r.fields().size() ? "" : r.fields().get(index).strip();
    }

    // ---------------------------------------------------------------------------------------------
    // CSV
    // ---------------------------------------------------------------------------------------------

    /** A record of the file: its fields, the line it starts on, its text as written. */
    private record Record(List<String> fields, int line, String text) {
        boolean blank() {
            return fields.stream().allMatch(String::isBlank);
        }

        /** Blank, or a comment: OIP's export starts with {@code # I/O list - <project>}. */
        boolean skipped() {
            return blank() || comment(text);
        }
    }

    private static boolean comment(String line) {
        return line.stripLeading().startsWith("#");
    }

    /** The separator that splits the header into the most known column names (comma on a tie). */
    private static char separator(String text) {
        String header = text.lines().filter(l -> !l.isBlank() && !comment(l)).findFirst().orElse("")
            .toLowerCase(Locale.ROOT);
        char best = ',';
        long bestCount = -1;
        for (char candidate : SEPARATORS) {
            long count = java.util.Arrays.stream(header.split(Pattern.quote(String.valueOf(candidate))))
                .map(s -> s.strip().replace("\"", "")).filter(COLUMNS::contains).count();
            if (count > bestCount) {
                best = candidate;
                bestCount = count;
            }
        }
        return best;
    }

    private static List<Record> records(String text, char separator) {
        List<Record> records = new ArrayList<>();
        List<String> fields = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        StringBuilder raw = new StringBuilder();
        boolean quoted = false;
        int line = 1;
        int start = 1;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quoted) {
                if (c == '"' && i + 1 < text.length() && text.charAt(i + 1) == '"') {
                    field.append('"');
                    raw.append("\"\"");
                    i++;
                } else if (c == '"') {
                    quoted = false;
                    raw.append(c);
                } else {
                    if (c == '\n') {
                        line++;
                    }
                    if (c != '\r') {
                        field.append(c);
                        raw.append(c);
                    }
                }
            } else if (c == '"') {
                quoted = true;
                raw.append(c);
            } else if (c == separator) {
                fields.add(field.toString());
                field.setLength(0);
                raw.append(c);
            } else if (c == '\n') {
                fields.add(field.toString());
                records.add(new Record(List.copyOf(fields), start, raw.toString()));
                fields.clear();
                field.setLength(0);
                raw.setLength(0);
                line++;
                start = line;
            } else if (c != '\r') {
                field.append(c);
                raw.append(c);
            }
        }
        if (!field.isEmpty() || !fields.isEmpty()) {
            fields.add(field.toString());
            records.add(new Record(List.copyOf(fields), start, raw.toString()));
        }
        return records;
    }
}
