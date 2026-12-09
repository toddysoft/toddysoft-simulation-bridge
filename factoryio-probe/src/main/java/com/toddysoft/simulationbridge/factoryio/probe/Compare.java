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

import java.io.PrintStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/** Compares the tag lists the two drivers report. */
final class Compare {

    /** One tag as a driver reports it when browsing: canonical address and name. */
    record TagRow(String address, String name) {
    }

    enum Status {
        SAME("same"), DIFFERS("differs"), ONLY_WEB("only web"), ONLY_SHM("only shm");

        final String label;

        Status(String label) {
            this.label = label;
        }
    }

    /** One line of the report; {@code address} is the web side's address for a moved tag. */
    record Row(String address, String name, Status status, String detail) {

        String label() {
            return detail == null ? status.label : status.label + " (" + detail + ")";
        }
    }

    record Report(List<Row> rows) {

        int count(Status status) {
            return (int) rows.stream().filter(r -> r.status() == status).count();
        }

        Row row(String address) {
            return rows.stream().filter(r -> r.address().equals(address)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("no row " + address));
        }

        void print(PrintStream out) {
            out.println("Tags");
            out.printf(Locale.ROOT, "  %-16s %-32s %-6s %-5s  %s%n", "address", "name", "dir", "type", "status");
            for (Row row : rows) {
                String[] parts = row.address().split("/");
                out.printf(Locale.ROOT, "  %-16s %-32s %-6s %-5s  %s%n", row.address(), row.name(),
                    parts.length > 0 ? parts[0] : "", parts.length > 1 ? parts[1] : "", row.label());
            }
            out.printf(Locale.ROOT, "  same: %d, differs: %d, only web: %d, only shm: %d%n", count(Status.SAME),
                count(Status.DIFFERS), count(Status.ONLY_WEB), count(Status.ONLY_SHM));
        }
    }

    private static final Map<String, Integer> TYPE_ORDER = Map.of("BIT", 0, "INT", 1, "FLOAT", 2);

    private Compare() {
    }

    /**
     * Joins both lists on the address; tags seen on one side only whose name appears exactly once on
     * each side are reported as one tag at different addresses.
     */
    static Report compare(List<TagRow> web, List<TagRow> shm) {
        Map<String, TagRow> webByAddress = byAddress(web);
        Map<String, TagRow> shmByAddress = byAddress(shm);
        List<Row> rows = new ArrayList<>();
        List<TagRow> onlyWeb = new ArrayList<>();
        List<TagRow> onlyShm = new ArrayList<>();
        for (TagRow w : webByAddress.values()) {
            TagRow s = shmByAddress.get(w.address());
            if (s == null) {
                onlyWeb.add(w);
            } else if (Objects.equals(w.name(), s.name())) {
                rows.add(new Row(w.address(), w.name(), Status.SAME, null));
            } else {
                rows.add(new Row(w.address(), w.name(), Status.DIFFERS,
                    "name: web '" + w.name() + "', shm '" + s.name() + "'"));
            }
        }
        for (TagRow s : shmByAddress.values()) {
            if (!webByAddress.containsKey(s.address())) {
                onlyShm.add(s);
            }
        }
        for (TagRow w : List.copyOf(onlyWeb)) {
            List<TagRow> sameName = onlyShm.stream().filter(s -> Objects.equals(s.name(), w.name())).toList();
            long webSameName = onlyWeb.stream().filter(o -> Objects.equals(o.name(), w.name())).count();
            if (sameName.size() == 1 && webSameName == 1 && w.name() != null && !w.name().isBlank()) {
                TagRow s = sameName.getFirst();
                rows.add(new Row(w.address(), w.name(), Status.DIFFERS,
                    "address: web " + w.address() + ", shm " + s.address()));
                onlyWeb.remove(w);
                onlyShm.remove(s);
            }
        }
        onlyWeb.forEach(w -> rows.add(new Row(w.address(), w.name(), Status.ONLY_WEB, null)));
        onlyShm.forEach(s -> rows.add(new Row(s.address(), s.name(), Status.ONLY_SHM, null)));
        rows.sort(Comparator.comparing(Compare::sortKey));
        return new Report(rows);
    }

    private static Map<String, TagRow> byAddress(List<TagRow> rows) {
        Map<String, TagRow> map = new LinkedHashMap<>();
        rows.forEach(r -> map.putIfAbsent(r.address(), r));
        return map;
    }

    /** INPUT before OUTPUT, BIT before INT before FLOAT, then by number. */
    private static String sortKey(Row row) {
        String[] parts = row.address().split("/");
        if (parts.length != 3) {
            return row.address();
        }
        int number;
        try {
            number = Integer.parseInt(parts[2]);
        } catch (NumberFormatException e) {
            number = 0;
        }
        return String.format(Locale.ROOT, "%s/%d/%05d", parts[0], TYPE_ORDER.getOrDefault(parts[1], 9), number);
    }
}
