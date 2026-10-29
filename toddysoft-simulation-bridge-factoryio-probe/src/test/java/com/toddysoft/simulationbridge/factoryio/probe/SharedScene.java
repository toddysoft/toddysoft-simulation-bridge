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

import com.toddysoft.simulationbridge.factoryio.driver.shm.connection.ShmFixture;
import com.toddysoft.simulationbridge.factoryio.driver.web.fake.FakeFactoryIo;
import com.toddysoft.simulationbridge.factoryio.driver.web.fake.TagStore;
import com.toddysoft.simulationbridge.factoryio.driver.web.tag.Direction;
import com.toddysoft.simulationbridge.factoryio.driver.web.tag.TagType;

/**
 * Backs the fake Web API with the shared-memory fixture, so that both drivers see one scene, as
 * they do with a real Factory I/O.
 */
final class SharedScene implements TagStore {

    private final ShmFixture fixture;

    SharedScene(ShmFixture fixture) {
        this.fixture = fixture;
    }

    @Override
    public Object get(FakeFactoryIo.FakeTag tag) {
        return fixture.get(direction(tag), type(tag), tag.address());
    }

    @Override
    public void set(FakeFactoryIo.FakeTag tag, Object value) {
        fixture.set(direction(tag), type(tag), tag.address(), value);
    }

    private static Direction direction(FakeFactoryIo.FakeTag tag) {
        return Direction.fromWebApiKind(tag.kind()).orElseThrow();
    }

    private static TagType type(FakeFactoryIo.FakeTag tag) {
        return TagType.fromWebApiType(tag.type()).orElseThrow();
    }
}
