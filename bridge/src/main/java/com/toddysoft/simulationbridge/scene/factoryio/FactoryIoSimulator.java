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

package com.toddysoft.simulationbridge.scene.factoryio;

import com.toddysoft.simulationbridge.model.Config;
import com.toddysoft.simulationbridge.model.SimulatorType;
import com.toddysoft.simulationbridge.scene.Simulator;
import com.toddysoft.simulationbridge.state.TagInfo;
import java.util.List;
import java.util.Optional;
import java.util.function.UnaryOperator;

/**
 * Factory I/O, reached through the {@code factory-io-web} or {@code factory-io-shm} driver: the driver
 * browses the scene's tags, and their addresses ({@code INPUT/FLOAT/0}) are the driver's own.
 */
public final class FactoryIoSimulator implements Simulator {

    public static final FactoryIoSimulator INSTANCE = new FactoryIoSimulator();

    private FactoryIoSimulator() {
    }

    @Override
    public SimulatorType type() {
        return SimulatorType.FACTORY_IO;
    }

    @Override
    public Optional<List<TagInfo>> tags(Config config) {
        return Optional.empty();
    }

    @Override
    public UnaryOperator<String> addressing(Config config) {
        return UnaryOperator.identity();
    }

    @Override
    public boolean polled() {
        return false;
    }

    @Override
    public List<String> actions() {
        return List.of("refresh");
    }

    @Override
    public List<String> limits() {
        return List.of("the shared-memory access (factory-io-shm) works only on the Windows machine running "
            + "Factory I/O, in the same user session");
    }

    @Override
    public String tagsHint() {
        return "the scene's tags come from browsing";
    }

    @Override
    public String connectionHint() {
        return null;
    }
}
