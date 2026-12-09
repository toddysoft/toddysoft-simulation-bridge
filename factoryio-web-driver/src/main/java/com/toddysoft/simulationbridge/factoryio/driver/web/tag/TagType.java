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

import org.apache.plc4x.java.api.types.PlcValueType;

import java.util.Locale;
import java.util.Optional;

/** The three tag types Factory I/O's Web API has, with their address ranges and PLC4X value types. */
public enum TagType {
    BIT(512, PlcValueType.BOOL),
    INT(256, PlcValueType.DINT),
    FLOAT(256, PlcValueType.REAL);

    private final int addressCount;
    private final PlcValueType plcValueType;

    TagType(int addressCount, PlcValueType plcValueType) {
        this.addressCount = addressCount;
        this.plcValueType = plcValueType;
    }

    /** Number of addresses per direction: valid addresses are {@code 0} to {@code addressCount() - 1}. */
    public int addressCount() {
        return addressCount;
    }

    /** {@code BOOL}, {@code DINT} or {@code REAL}. */
    public PlcValueType plcValueType() {
        return plcValueType;
    }

    /** Parses a type keyword of the address syntax ({@code BIT}, {@code INT}, {@code FLOAT}), ignoring case. */
    public static Optional<TagType> parse(String keyword) {
        for (TagType type : values()) {
            if (type.name().equals(keyword.toUpperCase(Locale.ROOT))) {
                return Optional.of(type);
            }
        }
        return Optional.empty();
    }

    /** Parses the Web API's {@code type} ({@code "Bit"}, {@code "Int"}, {@code "Float"}), ignoring case. */
    public static Optional<TagType> fromWebApiType(String type) {
        return type == null ? Optional.empty() : parse(type);
    }
}
