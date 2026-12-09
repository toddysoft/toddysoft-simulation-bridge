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

package com.toddysoft.simulationbridge.factoryio.driver.shm.connection;

import com.toddysoft.simulationbridge.factoryio.driver.web.connection.Plc;
import com.toddysoft.simulationbridge.factoryio.driver.web.tag.Direction;
import com.toddysoft.simulationbridge.factoryio.driver.web.tag.TagType;
import org.apache.plc4x.java.api.PlcConnection;
import org.apache.plc4x.java.api.messages.PlcBrowseItem;
import org.apache.plc4x.java.api.messages.PlcBrowseResponse;
import org.apache.plc4x.java.api.types.PlcResponseCode;
import org.apache.plc4x.java.api.types.PlcSubscriptionType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Browsing with the shared-memory driver. */
class BrowseTest {

    private ShmFixture fixture;
    private PlcConnection connection;

    @BeforeEach
    void open() throws Exception {
        fixture = ShmFixture.fillingTank();
        connection = fixture.open();
    }

    @AfterEach
    void close() throws Exception {
        connection.close();
        fixture.close();
    }

    private List<PlcBrowseItem> browse(PlcConnection c, String query) throws Exception {
        PlcBrowseResponse response = c.browseRequestBuilder().addQuery("q", query).build().execute()
            .get(5, TimeUnit.SECONDS);
        assertEquals(PlcResponseCode.OK, response.getResponseCode("q"));
        return response.getValues("q");
    }

    @Test
    void starReturnsEveryNamedTagOnce() throws Exception {
        List<PlcBrowseItem> items = browse(connection, "*");
        assertEquals(21, items.size());
        assertEquals(21, items.stream().map(i -> i.getTag().getAddressString()).distinct().count());
        PlcBrowseItem level = items.stream().filter(i -> i.getName().equals("Level meter")).findFirst().orElseThrow();
        assertEquals("INPUT/FLOAT/0", level.getTag().getAddressString());
        assertTrue(level.isReadable());
        assertFalse(level.isWritable());
        assertEquals(Set.of(PlcSubscriptionType.CHANGE_OF_STATE, PlcSubscriptionType.CYCLIC),
            level.getSupportedSubscriptionTypes());
        assertEquals(Set.of("name"), level.getOptions().keySet());
        assertEquals("Level meter", level.getOptions().get("name").getString());
    }

    @Test
    void browsedAddressesCanBeRead() throws Exception {
        for (PlcBrowseItem item : browse(connection, "*")) {
            String address = item.getTag().getAddressString();
            assertEquals(PlcResponseCode.OK, Plc.read(connection, address).getResponseCode(address), address);
        }
    }

    @Test
    void wildcardsFilter() throws Exception {
        assertEquals(Set.of("Start", "Start light"), names(browse(connection, "name:Start*")));
        assertEquals(Set.of("Start light"), names(browse(connection, "OUTPUT/name:Start*")));
    }

    @Test
    void sceneChangesAreSeenOnTheNextBrowse() throws Exception {
        fixture.name(Direction.INPUT, TagType.FLOAT, 0, "");
        fixture.name(Direction.INPUT, TagType.FLOAT, 3, "Pressure");
        Set<String> names = names(browse(connection, "*"));
        assertFalse(names.contains("Level meter"));
        assertTrue(names.contains("Pressure"));
    }

    @Test
    void noSceneMeansNothingToBrowse() throws Exception {
        try (ShmFixture empty = ShmFixture.empty(); PlcConnection none = empty.open()) {
            assertTrue(browse(none, "*").isEmpty());
        }
    }

    private static Set<String> names(List<PlcBrowseItem> items) {
        return items.stream().map(PlcBrowseItem::getName).collect(Collectors.toSet());
    }
}
