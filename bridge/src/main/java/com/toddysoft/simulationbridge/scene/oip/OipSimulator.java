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

import com.toddysoft.simulationbridge.model.Config;
import com.toddysoft.simulationbridge.model.IoList;
import com.toddysoft.simulationbridge.model.SceneTag;
import com.toddysoft.simulationbridge.model.SimulatorType;
import com.toddysoft.simulationbridge.scene.Simulator;
import com.toddysoft.simulationbridge.state.TagInfo;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.UnaryOperator;

/**
 * Open Industry Project, reached through OIP's Modbus TCP server ("The PLC polls the simulator") with
 * whichever {@code modbus-tcp} driver is installed. Modbus cannot list tags, so the scene's tags come from
 * OIP's exported I/O list, stored in the configuration; their OIP addresses become Modbus addresses
 * ({@link OipAddress}).
 */
public final class OipSimulator implements Simulator {

    public static final OipSimulator INSTANCE = new OipSimulator();

    /** Where imported tags come from, for {@link TagInfo#origin()}. */
    public static final String IMPORTED = "imported";

    private OipSimulator() {
    }

    @Override
    public SimulatorType type() {
        return SimulatorType.OIP;
    }

    @Override
    public Optional<List<TagInfo>> tags(Config config) {
        IoList list = config.ioList();
        if (list == null) {
            return Optional.of(List.of());
        }
        return Optional.of(list.tags().stream().map(t -> new TagInfo(t.address(), t.name(), t.type(),
            !t.isRemoved() && t.isSensor(), !t.isRemoved() && !t.isSensor(), IMPORTED, null, false)).toList());
    }

    @Override
    public UnaryOperator<String> addressing(Config config) {
        Map<String, String> driver = new HashMap<>();
        if (config.ioList() != null) {
            for (SceneTag t : config.ioList().tags()) {
                try {
                    driver.put(t.address(), OipAddress.parse(t.address()).driverAddress(t.type()));
                } catch (IllegalArgumentException e) {
                    // refused when the configuration was validated; nothing to translate
                }
            }
        }
        Map<String, String> table = Map.copyOf(driver);
        return address -> table.getOrDefault(address, address);
    }

    /** OIP's server is read at the bridge's own fast pace; Modbus has no change notifications. */
    @Override
    public boolean polled() {
        return true;
    }

    @Override
    public List<String> actions() {
        return List.of("import", "reimport");
    }

    @Override
    public List<String> limits() {
        return List.of("OIP's Modbus server does not carry bytes (%IB), 64-bit values (%IL) or memory (%M)",
            "OIP's desktop app is needed: external PLC connections do not work in the web version");
    }

    @Override
    public String tagsHint() {
        return "the scene's tags come from OIP's I/O list";
    }

    @Override
    public String connectionHint() {
        return "Is OIP's desktop app playing, with Simulation > Controller Properties… → \"An external PLC\", "
            + "\"The PLC polls the simulator\" on this port? Access from another machine needs \"Reachable from the "
            + "network\".";
    }
}
