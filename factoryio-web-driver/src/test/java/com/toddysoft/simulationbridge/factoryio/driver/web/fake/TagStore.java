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

package com.toddysoft.simulationbridge.factoryio.driver.web.fake;

/**
 * Where {@link FakeFactoryIo} keeps tag values. The default keeps them in memory; the probe's tests
 * back the fake with the shared-memory fixture so that both drivers see one scene.
 */
public interface TagStore {

    /** The current value: {@code Boolean} for bits, {@code Integer} for ints, {@code Float} for floats. */
    Object get(FakeFactoryIo.FakeTag tag);

    /** Sets the value (already converted to the tag's Java type). */
    void set(FakeFactoryIo.FakeTag tag, Object value);
}
