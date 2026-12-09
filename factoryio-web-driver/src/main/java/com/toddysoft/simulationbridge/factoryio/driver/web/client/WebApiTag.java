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

package com.toddysoft.simulationbridge.factoryio.driver.web.client;

import com.toddysoft.simulationbridge.factoryio.driver.web.catalogue.TagInfo;
import com.toddysoft.simulationbridge.factoryio.driver.web.tag.Direction;
import com.toddysoft.simulationbridge.factoryio.driver.web.tag.TagType;

/**
 * One entry of {@code GET /api/tags}.
 *
 * @param value       current value ({@code Boolean}, {@code Integer} or {@code Float})
 * @param forcedValue forced value as reported, may be {@code null}
 */
public record WebApiTag(String name, String id, int address, TagType type, Direction direction, Object value,
                        boolean openCircuit, boolean shortCircuit, boolean forced, Object forcedValue) {

    public TagInfo toTagInfo() {
        return new TagInfo(direction, type, address, name, id,
            new TagInfo.TagStatus(forced, forcedValue, openCircuit, shortCircuit));
    }
}
