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

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CompareTest {

    private static final List<Compare.TagRow> WEB = List.of(
        new Compare.TagRow("INPUT/FLOAT/0", "Level meter"),
        new Compare.TagRow("INPUT/BIT/0", "Start"),
        new Compare.TagRow("OUTPUT/BIT/0", "Start light"),
        new Compare.TagRow("OUTPUT/FLOAT/0", "Fill valve"),
        new Compare.TagRow("OUTPUT/INT/0", "SP"));

    @Test
    void identicalListsAreAllSame() {
        Compare.Report report = Compare.compare(WEB, WEB);
        assertEquals(5, report.count(Compare.Status.SAME));
        assertTrue(report.rows().stream().allMatch(r -> r.status() == Compare.Status.SAME));
    }

    @Test
    void differencesAreReported() {
        List<Compare.TagRow> shm = new ArrayList<>(WEB);
        shm.remove(4);                                              // SP only on the web side
        shm.set(1, new Compare.TagRow("INPUT/BIT/0", "Start button")); // renamed
        shm.add(new Compare.TagRow("INPUT/INT/3", "Counter"));       // only in shared memory
        shm.set(3, new Compare.TagRow("OUTPUT/FLOAT/5", "Fill valve")); // moved
        Compare.Report report = Compare.compare(WEB, shm);

        assertEquals(Compare.Status.SAME, report.row("INPUT/FLOAT/0").status());
        assertEquals(Compare.Status.DIFFERS, report.row("INPUT/BIT/0").status());
        assertEquals("name: web 'Start', shm 'Start button'", report.row("INPUT/BIT/0").detail());
        assertEquals(Compare.Status.ONLY_WEB, report.row("OUTPUT/INT/0").status());
        assertEquals(Compare.Status.ONLY_SHM, report.row("INPUT/INT/3").status());
        assertEquals(Compare.Status.DIFFERS, report.row("OUTPUT/FLOAT/0").status());
        assertEquals("address: web OUTPUT/FLOAT/0, shm OUTPUT/FLOAT/5", report.row("OUTPUT/FLOAT/0").detail());

        assertEquals(2, report.count(Compare.Status.SAME));
        assertEquals(2, report.count(Compare.Status.DIFFERS));
        assertEquals(1, report.count(Compare.Status.ONLY_WEB));
        assertEquals(1, report.count(Compare.Status.ONLY_SHM));

        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        report.print(new PrintStream(buffer, true, StandardCharsets.UTF_8));
        String text = buffer.toString(StandardCharsets.UTF_8);
        assertTrue(text.contains("only web"), text);
        assertTrue(text.contains("only shm"), text);
        assertTrue(text.contains("differs (name: web 'Start', shm 'Start button')"), text);
        assertTrue(text.contains("same: 2, differs: 2, only web: 1, only shm: 1"), text);
        assertTrue(text.contains("INPUT  FLOAT"), text);
    }

    @Test
    void oneSideOnly() {
        Compare.Report report = Compare.compare(WEB, List.of());
        assertEquals(5, report.count(Compare.Status.ONLY_WEB));
    }
}
