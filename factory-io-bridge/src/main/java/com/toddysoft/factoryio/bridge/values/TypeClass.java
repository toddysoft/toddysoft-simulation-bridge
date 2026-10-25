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

package com.toddysoft.factoryio.bridge.values;

import org.apache.plc4x.java.api.types.PlcValueType;

/** Groups of PLC4X value types that convert into each other (research R5). */
public enum TypeClass {
    BOOLEAN, INTEGER, FLOAT, TEXT, OTHER, UNKNOWN;

    public static TypeClass of(PlcValueType type) {
        if (type == null) {
            return UNKNOWN;
        }
        return switch (type) {
            case NULL -> UNKNOWN;
            case BOOL -> BOOLEAN;
            case BYTE, WORD, DWORD, LWORD, SINT, USINT, INT, UINT, DINT, UDINT, LINT, ULINT -> INTEGER;
            case REAL, LREAL -> FLOAT;
            case CHAR, WCHAR, STRING, WSTRING -> TEXT;
            default -> OTHER;
        };
    }
}
