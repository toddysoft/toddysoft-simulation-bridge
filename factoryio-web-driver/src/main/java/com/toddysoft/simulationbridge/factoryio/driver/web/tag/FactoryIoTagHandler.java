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

import org.apache.plc4x.java.api.exceptions.PlcInvalidTagException;
import org.apache.plc4x.java.spi.drivers.tags.PlcTagHandler;

/** Parses Factory I/O tag addresses and browse queries; shared by both Factory I/O drivers. */
public class FactoryIoTagHandler implements PlcTagHandler {

    @Override
    public FactoryIoTag parseTag(String tagAddress) throws PlcInvalidTagException {
        return FactoryIoTag.of(tagAddress);
    }

    @Override
    public FactoryIoQuery parseQuery(String query) throws PlcInvalidTagException {
        return FactoryIoQuery.of(query);
    }
}
