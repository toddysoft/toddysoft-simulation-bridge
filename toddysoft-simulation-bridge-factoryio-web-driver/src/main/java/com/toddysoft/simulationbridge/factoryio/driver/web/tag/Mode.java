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

import java.util.Optional;

/**
 * How a write is applied, given as the tag option {@code {mode: ...}}. Only the Web API driver
 * supports modes other than {@link #NORMAL}; reads ignore the mode.
 */
public enum Mode {
    /** Set the value (default). */
    NORMAL("normal"),
    /** Force the tag to the written value. */
    FORCE("force"),
    /** Release a forced tag (not a fault); the written value is ignored. */
    RELEASE("release"),
    /** Fault injection on a bit: writing {@code true} makes it read always on (short circuit), {@code false} removes that fault. */
    ALWAYS_ON("always-on"),
    /** Fault injection on a bit: writing {@code true} makes it read always off (open circuit), {@code false} removes that fault. */
    ALWAYS_OFF("always-off");

    private final String keyword;

    Mode(String keyword) {
        this.keyword = keyword;
    }

    /** The keyword used in the address option, e.g. {@code always-on}. */
    public String keyword() {
        return keyword;
    }

    /** Whether the written value is ignored (only {@code release}). */
    public boolean ignoresValue() {
        return this == RELEASE;
    }

    /** Parses a mode keyword (exact, lower case). */
    public static Optional<Mode> parse(String keyword) {
        for (Mode mode : values()) {
            if (mode.keyword.equals(keyword)) {
                return Optional.of(mode);
            }
        }
        return Optional.empty();
    }
}
