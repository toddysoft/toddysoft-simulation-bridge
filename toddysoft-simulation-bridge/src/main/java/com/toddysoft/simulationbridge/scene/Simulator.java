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

import com.toddysoft.simulationbridge.model.Config;
import com.toddysoft.simulationbridge.model.SimulatorType;
import com.toddysoft.simulationbridge.scene.factoryio.FactoryIoSimulator;
import com.toddysoft.simulationbridge.scene.oip.OipSimulator;
import com.toddysoft.simulationbridge.state.TagInfo;
import java.util.List;
import java.util.Optional;
import java.util.function.UnaryOperator;

/**
 * What differs between simulators on the scene side. The scene is a PLC4X connection like every PLC; a
 * simulator only decides where the scene's tags come from, how its addresses reach the driver, and what
 * the UI offers and explains. Implementations are stateless and thread-safe.
 */
public interface Simulator {

    SimulatorType type();

    /**
     * The scene's tags when they do not come from the driver, with {@code readable} for sensors and
     * {@code writable} for actuators; empty when the driver browses them.
     */
    Optional<List<TagInfo>> tags(Config config);

    /** Turns an address of the scene (as mappings store it) into the address the driver understands. */
    UnaryOperator<String> addressing(Config config);

    /**
     * Whether the scene is polled at its connection's poll interval even if the driver offers
     * subscriptions (a driver's emulated subscriptions poll at their own pace).
     */
    boolean polled();

    /** What the scene panel offers: {@code refresh}, or {@code import} and {@code reimport}. */
    List<String> actions();

    /** What the simulator cannot do through the bridge, for the UI. */
    List<String> limits();

    /** Where the scene's tags come from, for messages about a missing tag. */
    String tagsHint();

    /** Shown with an error of the scene connection, or {@code null}. */
    String connectionHint();

    static Simulator of(SimulatorType type) {
        return switch (type) {
            case FACTORY_IO -> FactoryIoSimulator.INSTANCE;
            case OIP -> OipSimulator.INSTANCE;
        };
    }
}
