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

package com.toddysoft.simulationbridge.scene;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.toddysoft.simulationbridge.model.Config;
import com.toddysoft.simulationbridge.model.ConnectionConfig;
import com.toddysoft.simulationbridge.model.IoList;
import com.toddysoft.simulationbridge.model.Role;
import com.toddysoft.simulationbridge.model.SceneTag;
import com.toddysoft.simulationbridge.model.SimulatorType;
import com.toddysoft.simulationbridge.state.TagInfo;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** What each simulator decides: defaults, where the scene's tags come from, and how its addresses reach the driver. */
class SimulatorTest {

    @Test
    void factoryIoKeepsTodaysBehaviour() {
        assertEquals(17, SimulatorType.FACTORY_IO.defaultScenePollMs());
        assertEquals("INPUT/BIT/496", SimulatorType.FACTORY_IO.defaultRunStateTag());
        assertFalse(SimulatorType.FACTORY_IO.watchdogDefault());

        Simulator s = Simulator.of(SimulatorType.FACTORY_IO);
        Config config = factoryIo();
        assertTrue(s.tags(config).isEmpty(), "Factory I/O's tags come from browsing");
        assertEquals("OUTPUT/FLOAT/3", s.addressing(config).apply("OUTPUT/FLOAT/3"));
        assertFalse(s.polled(), "Factory I/O's drivers deliver changes themselves");
        assertEquals(List.of("refresh"), s.actions());
        assertTrue(s.limits().stream().anyMatch(l -> l.contains("Windows")), s.limits().toString());
        assertTrue(s.tagsHint().contains("browsing"), s.tagsHint());

        ConnectionConfig scene = config.scene().orElseThrow();
        assertEquals(17, scene.pollIntervalMs());
        assertEquals("INPUT/BIT/496", scene.runStateTag());
    }

    @Test
    void oipTakesItsTagsFromTheIoList() {
        assertEquals(5, SimulatorType.OIP.defaultScenePollMs());
        assertNull(SimulatorType.OIP.defaultRunStateTag());
        assertTrue(SimulatorType.OIP.watchdogDefault());

        Simulator s = Simulator.of(SimulatorType.OIP);
        Config config = oip();
        Map<String, TagInfo> tags = s.tags(config).orElseThrow().stream()
            .collect(Collectors.toMap(TagInfo::address, Function.identity()));
        assertEquals(4, tags.size());
        TagInfo eye = tags.get("%IX0.0");
        assertEquals("Eye1", eye.name());
        assertEquals("BOOL", eye.valueType());
        assertTrue(eye.readable());
        assertFalse(eye.writable(), "a sensor is only a source");
        TagInfo speed = tags.get("%QD50");
        assertEquals("REAL", speed.valueType());
        assertFalse(speed.readable(), "an actuator is only a target");
        assertTrue(speed.writable());
        TagInfo gone = tags.get("%IW3");
        assertFalse(gone.readable() || gone.writable(), "a removed tag carries no values");

        Function<String, String> addressing = s.addressing(config);
        assertEquals("discrete-input:1", addressing.apply("%IX0.0"));
        assertEquals("holding-register:101:REAL", addressing.apply("%QD50"));
        assertEquals("input-register:1:INT", addressing.apply("%IW0"));

        assertTrue(s.polled(), "OIP's Modbus server is polled at the bridge's own pace");
        assertEquals(List.of("import", "reimport"), s.actions());
        assertTrue(s.limits().stream().anyMatch(l -> l.contains("%IB") && l.contains("%IL") && l.contains("%M")),
            s.limits().toString());
        assertTrue(s.tagsHint().contains("I/O list"), s.tagsHint());

        ConnectionConfig scene = config.scene().orElseThrow();
        assertEquals(5, scene.pollIntervalMs());
        assertNull(scene.runStateTag());
    }

    private static Config factoryIo() {
        return Config.empty().withConnection(ConnectionConfig.create("Scene", Role.SCENE, "factory-io-web://localhost"));
    }

    private static Config oip() {
        IoList list = new IoList("/tmp/io.csv", Instant.parse("2026-10-29T10:00:00Z"), "sha256:00", List.of(
            new SceneTag("Eye1", null, "%IX0.0", "BOOL", "sensor", "DiffuseSensor1.Output", 2, null, null),
            new SceneTag("Level", null, "%IW0", "INT", "sensor", "Tank1.Level", 3, null, null),
            new SceneTag("Speed", null, "%QD50", "REAL", "actuator", "BeltConveyor2.Speed", 4, null, null),
            new SceneTag("Old", null, "%IW3", "INT", "sensor", "Gone.Value", 5, SceneTag.REMOVED, null)), List.of());
        return Config.empty().withSimulator(SimulatorType.OIP).withIoList(list)
            .withConnection(ConnectionConfig.create("OIP", Role.SCENE, "modbus-tcp://127.0.0.1:5020"));
    }
}
