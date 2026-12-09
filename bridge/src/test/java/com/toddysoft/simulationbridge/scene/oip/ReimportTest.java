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
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.toddysoft.simulationbridge.model.IoList;
import com.toddysoft.simulationbridge.model.MappingConfig;
import com.toddysoft.simulationbridge.model.SceneTag;
import com.toddysoft.simulationbridge.model.TagRef;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** Importing a changed I/O list again keeps the mappings and marks only what changed. */
class ReimportTest {

    private static final String SCENE = "c-scene";
    private static final Instant NOW = Instant.parse("2026-10-29T12:00:00Z");

    private static final String LIST_A = """
        Tag,Address,Type
        Eye1,%IX0.0,BOOL
        Eye2,%IX0.1,BOOL
        Level,%IW0,INT
        Speed,%QD50,REAL
        Gone,%QX0.0,BOOL
        Lamp,%QX0.1,BOOL
        Dup,%IX1.0,BOOL
        Dup,%IX1.1,BOOL
        """;

    /** Eye1 moved, Eye2 renamed, Level re-typed, Speed unchanged, Gone removed, Lamp on Gone's old place,
     *  the duplicates swapped names, Fresh added. */
    private static final String LIST_B = """
        Tag,Address,Type
        Eye1,%IX0.5,BOOL
        Eye2b,%IX0.1,BOOL
        Level,%IW0,UINT
        Speed,%QD50,REAL
        Lamp,%QX0.0,BOOL
        Dup,%IX1.0,BOOL
        Dup,%IX1.1,BOOL
        Fresh,%IX2.0,BOOL
        """;

    @Test
    void aFirstImportMarksNothing() throws Exception {
        Reimport.Outcome outcome = Reimport.merge(null, List.of(), SCENE, parse(LIST_A), "/tmp/a.csv", NOW);
        assertTrue(outcome.ioList().tags().stream().allMatch(t -> t.marker() == null));
        assertEquals("/tmp/a.csv", outcome.ioList().path());
        assertEquals(NOW, outcome.ioList().importedAt());
        assertTrue(outcome.ioList().fileHash().startsWith("sha256:"));
    }

    @Test
    void keepsMappingsAndMarksTheDifferences() throws Exception {
        IoList a = Reimport.merge(null, List.of(), SCENE, parse(LIST_A), "/tmp/a.csv", NOW).ioList();
        List<MappingConfig> mappings = List.of(
            mapping("m-eye1", SCENE, "%IX0.0", "plc", "eye1"),
            mapping("m-eye2", SCENE, "%IX0.1", "plc", "eye2"),
            mapping("m-level", SCENE, "%IW0", "plc", "level"),
            mapping("m-speed", "plc", "speed", SCENE, "%QD50"),
            mapping("m-gone", "plc", "gone", SCENE, "%QX0.0"),
            mapping("m-lamp", "plc", "lamp", SCENE, "%QX0.1"),
            mapping("m-dup", SCENE, "%IX1.1", "plc", "dup"),
            mapping("m-other", "plc", "a", "plc2", "b"));

        Reimport.Outcome outcome = Reimport.merge(a, mappings, SCENE, parse(LIST_B), "/tmp/b.csv", NOW);
        Map<String, SceneTag> byAddress = outcome.ioList().tags().stream()
            .collect(Collectors.toMap(SceneTag::address, Function.identity()));
        Map<String, MappingConfig> byId = outcome.mappings().stream()
            .collect(Collectors.toMap(MappingConfig::id, Function.identity()));

        assertEquals(SceneTag.ADDRESS_CHANGED, byAddress.get("%IX0.5").marker());
        assertEquals("%IX0.0", byAddress.get("%IX0.5").previous().address());
        assertEquals("%IX0.5", byId.get("m-eye1").source().address(), "the mapping follows the moved tag");

        assertEquals(SceneTag.RENAMED, byAddress.get("%IX0.1").marker());
        assertEquals("Eye2", byAddress.get("%IX0.1").previous().name());
        assertEquals("%IX0.1", byId.get("m-eye2").source().address());

        assertEquals(SceneTag.TYPE_CHANGED, byAddress.get("%IW0").marker());
        assertEquals("INT", byAddress.get("%IW0").previous().type());
        assertEquals("%IW0", byId.get("m-level").source().address(), "kept; the engine reports a conversion problem");

        assertNull(byAddress.get("%QD50").marker());
        assertEquals("%QD50", byId.get("m-speed").target().address());

        // Lamp moved onto Gone's address: Lamp follows by name, Gone is kept as removed under a placeholder
        assertEquals(SceneTag.ADDRESS_CHANGED, byAddress.get("%QX0.0").marker());
        assertEquals("Lamp", byAddress.get("%QX0.0").name());
        assertEquals("%QX0.0", byId.get("m-lamp").target().address());
        SceneTag gone = byAddress.get("(removed) %QX0.0");
        assertEquals(SceneTag.REMOVED, gone.marker());
        assertEquals("Gone", gone.name());
        assertEquals("(removed) %QX0.0", byId.get("m-gone").target().address(), "its mapping stays, inert");

        // duplicate names match by address
        assertNull(byAddress.get("%IX1.1").marker());
        assertEquals("%IX1.1", byId.get("m-dup").source().address());

        assertEquals(SceneTag.NEW, byAddress.get("%IX2.0").marker());
        assertEquals(byId.get("m-other"), mappings.getLast(), "mappings between PLCs are untouched");
        assertEquals(8, outcome.mappings().size(), "no mapping is dropped");
        assertEquals(Map.of(SceneTag.NEW, 1L, SceneTag.REMOVED, 1L, SceneTag.RENAMED, 1L, SceneTag.ADDRESS_CHANGED, 2L,
            SceneTag.TYPE_CHANGED, 1L), outcome.markers());
    }

    @Test
    void aRemovedTagThatComesBackIsMatchedAgain() throws Exception {
        IoList a = Reimport.merge(null, List.of(), SCENE, parse(LIST_A), "/tmp/a.csv", NOW).ioList();
        List<MappingConfig> mappings = List.of(mapping("m-eye1", SCENE, "%IX0.0", "plc", "eye1"));
        String without = LIST_A.replace("Eye1,%IX0.0,BOOL\n", "");
        Reimport.Outcome removed = Reimport.merge(a, mappings, SCENE, parse(without), "/tmp/a.csv", NOW);
        assertEquals(SceneTag.REMOVED, removed.ioList().tag("%IX0.0").orElseThrow().marker());
        assertEquals("%IX0.0", removed.mappings().getFirst().source().address());

        Reimport.Outcome back = Reimport.merge(removed.ioList(), removed.mappings(), SCENE, parse(LIST_A), "/tmp/a.csv", NOW);
        assertNull(back.ioList().tag("%IX0.0").orElseThrow().marker());
        assertEquals(1, back.ioList().tags().stream().filter(t -> t.name().equals("Eye1")).count());
    }

    @Test
    void acknowledgingClearsMarkersButKeepsRemovedTags() throws Exception {
        IoList a = Reimport.merge(null, List.of(), SCENE, parse(LIST_A), "/tmp/a.csv", NOW).ioList();
        IoList b = Reimport.merge(a, List.of(), SCENE, parse(LIST_B), "/tmp/b.csv", NOW).ioList();
        IoList one = Reimport.acknowledge(b, List.of("%IX2.0"));
        assertNull(one.tag("%IX2.0").orElseThrow().marker());
        assertEquals(SceneTag.RENAMED, one.tag("%IX0.1").orElseThrow().marker());
        IoList all = Reimport.acknowledge(b, null);
        assertTrue(all.tags().stream().allMatch(t -> t.marker() == null || t.isRemoved()));
        assertEquals(SceneTag.REMOVED, all.tag("(removed) %QX0.0").orElseThrow().marker());
    }

    private static IoListParser.Result parse(String csv) throws IoListException {
        return IoListParser.parse(csv.getBytes(StandardCharsets.UTF_8));
    }

    private static MappingConfig mapping(String id, String sourceConnection, String source, String targetConnection,
                                         String target) {
        return new MappingConfig(id, new TagRef(sourceConnection, source), new TagRef(targetConnection, target), true,
            null);
    }
}
