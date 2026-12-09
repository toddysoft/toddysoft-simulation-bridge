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

package com.toddysoft.simulationbridge.factoryio.driver.web.catalogue;

import com.toddysoft.simulationbridge.factoryio.driver.web.tag.Direction;
import com.toddysoft.simulationbridge.factoryio.driver.web.tag.FactoryIoTag;
import com.toddysoft.simulationbridge.factoryio.driver.web.tag.TagType;

import java.util.Objects;

/**
 * One tag of a scene as a driver sees it. Identity is (direction, type, address).
 *
 * @param direction input or output
 * @param type      bit, int or float
 * @param address   the Engine I/O address
 * @param name      the tag's name as reported (may carry surrounding spaces; compared trimmed)
 * @param id        the Web API's tag id, or the canonical address for shared memory
 * @param status    forced and fault state; {@code null} where the source has none (shared memory)
 */
public record TagInfo(Direction direction, TagType type, int address, String name, String id, TagStatus status) {

    public TagInfo {
        Objects.requireNonNull(direction, "direction");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(id, "id");
    }

    /** A tag without status information. */
    public static TagInfo of(Direction direction, TagType type, int address, String name, String id) {
        return new TagInfo(direction, type, address, name, id, null);
    }

    /** The canonical address, e.g. {@code INPUT/FLOAT/0}. */
    public String canonicalAddress() {
        return direction + "/" + type + "/" + address;
    }

    /** The tag for this entry's address. */
    public FactoryIoTag tag() {
        return FactoryIoTag.of(direction, type, address);
    }

    /**
     * Forced and fault state of a Web API tag.
     *
     * @param forced       whether the tag is forced
     * @param forcedValue  the forced value as reported (Boolean, Integer or Float), may be {@code null}
     * @param openCircuit  whether an open-circuit fault is set
     * @param shortCircuit whether a short-circuit fault is set
     */
    public record TagStatus(boolean forced, Object forcedValue, boolean openCircuit, boolean shortCircuit) {
    }
}
