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

package com.toddysoft.simulationbridge.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.Set;

/**
 * A tag of a scene whose tags are imported (OIP's I/O list), stored with the configuration.
 *
 * @param name        the {@code Tag} column, or the {@code Device} column when the tag has no name
 * @param displayName {@code true} when {@code name} came from {@code Device}; stored only when true
 * @param address     the OIP address, normalised ({@code %IX0.3}, {@code %QW4}, {@code %ID50}); the tag's
 *                    identity in mappings
 * @param type        the IEC type (BOOL, INT, UINT, WORD, DINT, UDINT, DWORD, REAL)
 * @param direction   {@code sensor} (the bridge reads it) or {@code actuator} (the bridge writes it)
 * @param device      the {@code Device} column (part and parameter), or {@code null}
 * @param line        the line in the imported file
 * @param marker      what the last re-import found ({@code new}, {@code removed}, {@code renamed},
 *                    {@code addressChanged}, {@code typeChanged}), or {@code null}
 * @param previous    the tag before the re-import, for the marker's explanation, or {@code null}
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record SceneTag(String name, Boolean displayName, String address, String type, String direction, String device,
                       int line, String marker, Previous previous) {

    public static final String SENSOR = "sensor";
    public static final String ACTUATOR = "actuator";

    public static final String NEW = "new";
    public static final String REMOVED = "removed";
    public static final String RENAMED = "renamed";
    public static final String ADDRESS_CHANGED = "addressChanged";
    public static final String TYPE_CHANGED = "typeChanged";
    public static final Set<String> MARKERS = Set.of(NEW, REMOVED, RENAMED, ADDRESS_CHANGED, TYPE_CHANGED);
    /** The identity of a removed tag whose address a newer list gave to another tag: {@code (removed) %QX0.0}. */
    public static final String REMOVED_PREFIX = "(removed) ";

    /** The tag as it was before a re-import changed it. */
    public record Previous(String name, String address, String type) {
    }

    public SceneTag {
        if (Boolean.FALSE.equals(displayName)) {
            displayName = null;
        }
    }

    @JsonIgnore
    public boolean isSensor() {
        return SENSOR.equals(direction);
    }

    @JsonIgnore
    public boolean isRemoved() {
        return REMOVED.equals(marker);
    }

    public SceneTag withMarker(String newMarker, Previous newPrevious) {
        return new SceneTag(name, displayName, address, type, direction, device, line, newMarker, newPrevious);
    }

    public SceneTag withAddress(String newAddress) {
        return new SceneTag(name, displayName, newAddress, type, direction, device, line, marker, previous);
    }
}
