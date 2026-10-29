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

package com.toddysoft.simulationbridge.engine;

import com.toddysoft.simulationbridge.model.Config;
import com.toddysoft.simulationbridge.scene.Simulator;
import com.toddysoft.simulationbridge.state.TagInfo;
import java.util.List;
import java.util.function.UnaryOperator;

/**
 * How a connection's tags are listed and addressed: by its driver (PLCs, and Factory I/O's scene), or by the
 * simulator (OIP's scene: imported tags, OIP addresses translated for the driver). Immutable.
 *
 * @param tags       the tags to list, or {@code null} to list what the driver browses (plus added tags)
 * @param addressing turns a listed address into the driver's address
 * @param polled     poll at the connection's interval even if the driver offers subscriptions
 */
record SceneView(List<TagInfo> tags, UnaryOperator<String> addressing, boolean polled) {

    /** The driver lists and addresses everything itself. */
    static final SceneView DRIVER = new SceneView(null, UnaryOperator.identity(), false);

    SceneView {
        tags = tags == null ? null : List.copyOf(tags);
    }

    /** The scene connection's view under the configuration's simulator. */
    static SceneView of(Config config) {
        Simulator simulator = Simulator.of(config.simulator());
        return new SceneView(simulator.tags(config).orElse(null), simulator.addressing(config), simulator.polled());
    }
}
