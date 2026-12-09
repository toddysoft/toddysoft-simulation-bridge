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
import org.apache.plc4x.java.api.types.PlcResponseCode;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CatalogueTest {

    private static final TagInfo LEVEL = TagInfo.of(Direction.INPUT, TagType.FLOAT, 0, "Level meter", "id-level");
    private static final TagInfo START_IN = TagInfo.of(Direction.INPUT, TagType.BIT, 0, "Start", "id-start-in");
    private static final TagInfo START_OUT = TagInfo.of(Direction.OUTPUT, TagType.BIT, 3, "Start", "id-start-out");
    private static final TagInfo PADDED = TagInfo.of(Direction.OUTPUT, TagType.INT, 1, " Counter ", "id-counter");

    private final Catalogue catalogue = new Catalogue(List.of(LEVEL, START_IN, START_OUT, PADDED));

    @Test
    void resolvesByIdentity() {
        Catalogue.Resolution r = catalogue.resolve(FactoryIoTag.of("INPUT/FLOAT/0"));
        assertEquals(PlcResponseCode.OK, r.code());
        assertSame(LEVEL, r.tag());
    }

    @Test
    void unknownAddressIsNotFound() {
        Catalogue.Resolution r = catalogue.resolve(FactoryIoTag.of("INPUT/FLOAT/1"));
        assertEquals(PlcResponseCode.NOT_FOUND, r.code());
        assertNull(r.tag());
        assertTrue(r.message().contains("INPUT/FLOAT/1"), r.message());
    }

    @Test
    void resolvesUniqueName() {
        assertSame(LEVEL, catalogue.resolve(FactoryIoTag.of("name:Level meter")).tag());
        assertSame(PADDED, catalogue.resolve(FactoryIoTag.of("name:Counter")).tag());
    }

    @Test
    void nameIsCaseSensitive() {
        assertEquals(PlcResponseCode.NOT_FOUND, catalogue.resolve(FactoryIoTag.of("name:level meter")).code());
    }

    @Test
    void ambiguousNameListsCandidates() {
        Catalogue.Resolution r = catalogue.resolve(FactoryIoTag.of("name:Start"));
        assertEquals(PlcResponseCode.INVALID_ADDRESS, r.code());
        assertNull(r.tag());
        assertTrue(r.message().contains("INPUT/BIT/0"), r.message());
        assertTrue(r.message().contains("OUTPUT/BIT/3"), r.message());
    }

    @Test
    void directionQualifierResolvesAmbiguity() {
        assertSame(START_OUT, catalogue.resolve(FactoryIoTag.of("OUTPUT/name:Start")).tag());
        assertSame(START_IN, catalogue.resolve(FactoryIoTag.of("INPUT/name:Start")).tag());
        assertEquals(PlcResponseCode.NOT_FOUND, catalogue.resolve(FactoryIoTag.of("OUTPUT/name:Level meter")).code());
    }

    @Test
    void lookupById() {
        assertSame(START_OUT, catalogue.byId("id-start-out").orElseThrow());
        assertTrue(catalogue.byId("nope").isEmpty());
    }

    @Test
    void tagsKeepTheirOrder() {
        assertEquals(List.of(LEVEL, START_IN, START_OUT, PADDED), catalogue.tags());
    }
}
