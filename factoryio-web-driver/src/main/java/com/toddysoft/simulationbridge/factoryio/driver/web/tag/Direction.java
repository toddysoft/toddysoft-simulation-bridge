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

package com.toddysoft.simulationbridge.factoryio.driver.web.tag;

import java.util.Locale;
import java.util.Optional;

/** Whether a tag is a scene input (sensor, read by the PLC) or output (actuator, written by it). */
public enum Direction {
    INPUT("Input"),
    OUTPUT("Output");

    private final String webApiKind;

    Direction(String webApiKind) {
        this.webApiKind = webApiKind;
    }

    /** The {@code kind} string the Web API reports for this direction ({@code "Input"}, {@code "Output"}). */
    public String webApiKind() {
        return webApiKind;
    }

    /** Parses a direction keyword of the address syntax, ignoring case. */
    public static Optional<Direction> parse(String keyword) {
        for (Direction direction : values()) {
            if (direction.name().equals(keyword.toUpperCase(Locale.ROOT))) {
                return Optional.of(direction);
            }
        }
        return Optional.empty();
    }

    /** Parses the Web API's {@code kind}, ignoring case (observed capitalized, documented in lower case). */
    public static Optional<Direction> fromWebApiKind(String kind) {
        return kind == null ? Optional.empty() : parse(kind);
    }
}
