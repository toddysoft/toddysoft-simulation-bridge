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

package com.toddysoft.bridge.factoryio.engine;

import org.apache.plc4x.java.api.value.PlcValue;

import java.util.Objects;

/**
 * A value read from a source tag: the PLC4X value (passed on for conversion) and its plain Java value
 * (compared and shown).
 */
public record SourceValue(PlcValue plcValue, Object object) {

    public static SourceValue of(PlcValue value) {
        return new SourceValue(value, value == null ? null : value.getObject());
    }

    public boolean sameAs(SourceValue other) {
        return other != null && Objects.equals(object, other.object);
    }
}
