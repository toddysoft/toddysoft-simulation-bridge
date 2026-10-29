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

import org.apache.plc4x.java.api.model.PlcTag;
import org.apache.plc4x.java.api.value.PlcValue;
import org.apache.plc4x.java.spi.values.DefaultPlcValueHandler;
import org.apache.plc4x.java.spi.values.PlcValueHandler;

/**
 * Turns the Java values of a write request into PLC4X values by their Java type only
 * ({@code Boolean} → BOOL, {@code Long} → LINT, {@code Double} → LREAL, ...), without converting them
 * to the tag's type. The connection then checks them against the resolved tag with
 * {@link TagValues#forWrite}, so that an out-of-range or wrongly typed value is reported as
 * {@code OUT_OF_RANGE} or {@code INVALID_DATATYPE} for that tag, the same way for addresses and names
 * (whose type is only known once resolved).
 */
public class FactoryIoValueHandler implements PlcValueHandler {

    private static final PlcTag UNTYPED = () -> "";

    @Override
    public PlcValue newPlcValue(PlcTag tag, Object value) {
        return newPlcValue(tag, new Object[] {value});
    }

    @Override
    public PlcValue newPlcValue(PlcTag tag, Object[] values) {
        return DefaultPlcValueHandler.of(UNTYPED, values);
    }
}
