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

import com.toddysoft.simulationbridge.factoryio.driver.web.catalogue.TagInfo;
import org.apache.plc4x.java.api.exceptions.PlcInvalidTagException;
import org.apache.plc4x.java.api.model.PlcQuery;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

class FactoryIoTagHandlerTest {

    private static final List<TagInfo> TAGS = List.of(
        TagInfo.of(Direction.INPUT, TagType.FLOAT, 0, "Level meter", "a"),
        TagInfo.of(Direction.INPUT, TagType.BIT, 0, "Start", "b"),
        TagInfo.of(Direction.OUTPUT, TagType.BIT, 0, "Start light", "c"),
        TagInfo.of(Direction.OUTPUT, TagType.BIT, 1, "Stop light", "d"),
        TagInfo.of(Direction.OUTPUT, TagType.FLOAT, 0, "Fill valve", "e"));

    private final FactoryIoTagHandler handler = new FactoryIoTagHandler();

    @Test
    void parseTagReturnsFactoryIoTags() {
        assertInstanceOf(FactoryIoTag.class, handler.parseTag("INPUT/FLOAT/0"));
        assertThrows(PlcInvalidTagException.class, () -> handler.parseTag("INPUT/WORD/0"));
    }

    @Test
    void starMatchesEverything() {
        assertEquals(TAGS, matching(handler.parseQuery("*")));
    }

    @Test
    void nameWildcards() {
        assertEquals(List.of(TAGS.get(1), TAGS.get(2)), matching(handler.parseQuery("name:Start*")));
        assertEquals(List.of(TAGS.get(2), TAGS.get(3)), matching(handler.parseQuery("name:St* light")));
        assertEquals(List.of(TAGS.get(3)), matching(handler.parseQuery("name:St?? light")));
        assertEquals(List.of(TAGS.get(2)), matching(handler.parseQuery("OUTPUT/name:Start*")));
        assertEquals(List.of(), matching(handler.parseQuery("name:start*")));
    }

    @Test
    void addressQueryMatchesOneTag() {
        assertEquals(List.of(TAGS.get(0)), matching(handler.parseQuery("INPUT/FLOAT/0")));
        assertEquals(List.of(), matching(handler.parseQuery("INPUT/FLOAT/1")));
    }

    @Test
    void invalidQueryIsRejected() {
        assertThrows(PlcInvalidTagException.class, () -> handler.parseQuery("INPUT/WORD/0"));
    }

    private static List<TagInfo> matching(PlcQuery query) {
        FactoryIoQuery q = assertInstanceOf(FactoryIoQuery.class, query);
        return TAGS.stream().filter(q::matches).toList();
    }
}
