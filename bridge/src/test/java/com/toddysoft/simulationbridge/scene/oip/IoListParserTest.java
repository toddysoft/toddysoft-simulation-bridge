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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.toddysoft.simulationbridge.model.RejectedRow;
import com.toddysoft.simulationbridge.model.SceneTag;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** OIP's "Export I/O List (.csv)": what its own importer accepts, and every row the bridge cannot carry. */
class IoListParserTest {

    @Test
    void readsTheExportFormat() throws Exception {
        IoListParser.Result result = IoListParser.parse(file("comma.csv"));
        assertEquals(List.of("%IX0.0", "%QX0.0", "%IW0", "%ID50", "%QD50"),
            result.tags().stream().map(SceneTag::address).toList());
        SceneTag eye = result.tags().getFirst();
        assertEquals("Eye1", eye.name());
        assertEquals("BOOL", eye.type());
        assertEquals(SceneTag.SENSOR, eye.direction());
        assertEquals("DiffuseSensor1.Output", eye.device());
        assertEquals(2, eye.line());
        assertNull(eye.displayName());
        assertEquals(SceneTag.ACTUATOR, result.tags().get(1).direction());
        SceneTag weight = result.tags().get(3);
        assertEquals("Scale1.Weight", weight.name(), "a tag without a name is named after its device");
        assertEquals(Boolean.TRUE, weight.displayName());
        assertTrue(result.rejected().isEmpty(), result.rejected().toString());
        assertTrue(result.flagged().isEmpty(), result.flagged().toString());
    }

    /** A file as OIP's desktop app writes it: a comment line first, directions from the PLC's side. */
    @Test
    void readsOipsOwnExport() throws Exception {
        IoListParser.Result result = IoListParser.parse(file("oip-export.csv"));
        assertEquals(List.of("%QX0.0", "%QX0.1", "%IX0.0", "%IX0.1", "%QW0", "%QD50", "%ID50", "%ID52"),
            result.tags().stream().map(SceneTag::address).toList());
        assertTrue(result.rejected().isEmpty(), result.rejected().toString());
        assertTrue(result.flagged().isEmpty(), "'PLC input' and 'PLC output' match the addresses: " + result.flagged());
        SceneTag run = result.tags().getFirst();
        assertEquals("BeltRun", run.name());
        assertEquals(SceneTag.ACTUATOR, run.direction());
        assertEquals(3, run.line(), "lines count the comment line");
        SceneTag count = result.tags().getLast();
        assertEquals("SpawnCount", count.name());
        assertEquals("DINT", count.type());
        assertEquals(SceneTag.SENSOR, count.direction());
        assertEquals("Spawner.countTag", count.device());
    }

    /** The I/O list of the multi-vendor line example carries every scene tag of its signal table. */
    @Test
    void readsTheMultiVendorLineExport() throws Exception {
        Path example = Path.of("..", "examples", "multi-vendor-line");
        IoListParser.Result result = IoListParser.parse(Files.readAllBytes(example.resolve("oip").resolve("io-list.csv")));
        assertTrue(result.rejected().isEmpty(), result.rejected().toString());
        assertTrue(result.flagged().isEmpty(), result.flagged().toString());
        Map<String, SceneTag> tags = result.tags().stream().collect(Collectors.toMap(SceneTag::name, Function.identity()));
        List<String> rows = Files.readAllLines(example.resolve("signals.csv"));
        int scene = 0;
        for (String row : rows.subList(1, rows.size())) {
            // signal, machine, kind, type, oip_tag: the first five columns never hold quotes or commas
            String[] f = row.split(",", 6);
            if (!f[2].equals("sensor") && !f[2].equals("actuator")) {
                continue;
            }
            scene++;
            SceneTag tag = tags.get(f[4]);
            assertTrue(tag != null, f[4] + " is not in the I/O list");
            assertEquals(f[3], tag.type(), f[4]);
            assertEquals(f[2].equals("sensor") ? SceneTag.SENSOR : SceneTag.ACTUATOR, tag.direction(), f[4]);
        }
        assertEquals(scene, result.tags().size(), "the I/O list has no tag the signal table does not name");
    }

    @Test
    void anExportWithoutPointsHasNoTags() throws Exception {
        IoListParser.Result result = IoListParser.parse(file("oip-export-empty.csv"));
        assertTrue(result.tags().isEmpty(), result.tags().toString());
        assertTrue(result.rejected().isEmpty(), "comment lines are not rows: " + result.rejected());
    }

    @Test
    void flagsAPlcDirectionThatContradictsTheAddress() throws Exception {
        IoListParser.Result result = IoListParser.parse("""
            Tag,Address,Type,Direction
            Eye,%IX0.0,BOOL,PLC output
            Run,%QX0.0,BOOL,PLC input
            """.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertEquals(List.of(2, 3), result.flagged().stream().map(IoListParser.Flag::line).toList());
    }

    @Test
    void acceptsAnyColumnOrderSemicolonsCaseAndBlankLines() throws Exception {
        IoListParser.Result result = IoListParser.parse(file("semicolon-reordered.csv"));
        assertEquals(2, result.tags().size(), result.toString());
        SceneTag conveyor = result.tags().get(1);
        assertEquals("%QX0.0", conveyor.address(), "address normalised");
        assertEquals("BOOL", conveyor.type(), "type upper-cased");
        assertEquals(4, conveyor.line(), "line counts the blank line");
        assertEquals(SceneTag.ACTUATOR, conveyor.direction(), "direction from the address when there is no column");
    }

    @Test
    void acceptsTabsAndAByteOrderMark() throws Exception {
        IoListParser.Result result = IoListParser.parse(file("tab-bom.csv"));
        assertEquals(List.of("Eye1", "Level"), result.tags().stream().map(SceneTag::name).toList());
    }

    @Test
    void readsQuotedFields() throws Exception {
        IoListParser.Result result = IoListParser.parse(file("quoted.csv"));
        assertEquals(List.of("Eye \"left\"", "Two\nlines", "After"), result.tags().stream().map(SceneTag::name).toList());
        assertEquals("Sensor, left", result.tags().getFirst().device());
        assertEquals(List.of(2, 3, 5), result.tags().stream().map(SceneTag::line).toList());
    }

    @Test
    void reportsEveryRowItCannotCarry() throws Exception {
        IoListParser.Result result = IoListParser.parse(file("rejects.csv"));
        Map<Integer, String> rejected = result.rejected().stream()
            .collect(Collectors.toMap(RejectedRow::line, RejectedRow::reason));
        assertTrue(rejected.get(2).contains("memory"), rejected.get(2));
        assertTrue(rejected.get(3).contains("bytes"), rejected.get(3));
        assertTrue(rejected.get(4).contains("64-bit"), rejected.get(4));
        assertTrue(rejected.get(5).contains("malformed"), rejected.get(5));
        assertTrue(rejected.get(6).contains("STRING"), rejected.get(6));
        assertTrue(rejected.get(7).contains("no address"), rejected.get(7));
        assertTrue(rejected.get(11).contains("%ID50") && rejected.get(11).contains("line 12"), rejected.get(11));
        assertTrue(rejected.get(12).contains("%IW101") && rejected.get(12).contains("line 11"), rejected.get(12));
        assertTrue(rejected.get(13).contains("line 8"), "the address is used in line 8: " + rejected.get(13));
        assertEquals(9, rejected.size(), rejected.toString());
        assertEquals("Counter,%MW10,INT,Input,,Counter1.Value", result.rejected().getFirst().text());

        Map<String, SceneTag> tags = result.tags().stream().collect(Collectors.toMap(SceneTag::address, Function.identity()));
        assertEquals(List.of("%IX0.0", "%IX0.1", "%IX0.2", "%IX1.0", "%IX1.1"),
            result.tags().stream().map(SceneTag::address).toList());
        assertEquals("Same", tags.get("%IX1.0").name(), "duplicate names are imported");
        Map<Integer, String> flagged = result.flagged().stream()
            .collect(Collectors.toMap(IoListParser.Flag::line, IoListParser.Flag::message));
        assertTrue(flagged.get(9).contains("Discrete input 7") && flagged.get(9).contains("discrete input 1"),
            flagged.get(9));
        assertTrue(flagged.get(10).contains("Output"), flagged.get(10));
        assertEquals(2, flagged.size(), flagged.toString());
    }

    @Test
    void refusesAFileThatIsNoIoList() {
        IoListException missing = assertThrows(IoListException.class, () -> IoListParser.parse(file("missing-columns.csv")));
        assertTrue(missing.getMessage().contains("Address"), missing.getMessage());
        IoListException empty = assertThrows(IoListException.class, () -> IoListParser.parse(file("empty.csv")));
        assertTrue(empty.getMessage().contains("empty"), empty.getMessage());
    }

    @Test
    void hashesTheBytes() throws Exception {
        assertEquals("sha256:e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", IoListParser.hash(new byte[0]));
    }

    private static byte[] file(String name) throws IOException {
        try (InputStream in = IoListParserTest.class.getResourceAsStream("io-lists/" + name)) {
            if (in == null) {
                throw new IOException("missing test file " + name);
            }
            return in.readAllBytes();
        }
    }
}
