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

package com.toddysoft.simulationbridge.factoryio.driver.web.connection;

import com.toddysoft.simulationbridge.factoryio.driver.web.fake.FakeFactoryIo;
import com.toddysoft.simulationbridge.factoryio.driver.web.tag.FactoryIoTag;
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
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Browsing with the Web API driver. */
class BrowseTest {

    private FakeFactoryIo fake;
    private PlcConnection connection;

    @BeforeEach
    void open() throws Exception {
        fake = FakeFactoryIo.start();
        connection = Plc.open(fake.connectionString("catalogue-refresh-ms=0"));
    }

    @AfterEach
    void close() throws Exception {
        connection.close();
        fake.close();
    }

    private List<PlcBrowseItem> browse(String query) throws Exception {
        PlcBrowseResponse response = connection.browseRequestBuilder().addQuery("q", query).build().execute()
            .get(5, TimeUnit.SECONDS);
        assertEquals(PlcResponseCode.OK, response.getResponseCode("q"));
        return response.getValues("q");
    }

    @Test
    void starReturnsEveryTagOnce() throws Exception {
        List<PlcBrowseItem> items = browse("*");
        assertEquals(21, items.size());
        Set<String> addresses = items.stream().map(i -> i.getTag().getAddressString()).collect(Collectors.toSet());
        assertEquals(21, addresses.size());
        PlcBrowseItem level = items.stream().filter(i -> i.getName().equals("Level meter")).findFirst().orElseThrow();
        assertEquals("INPUT/FLOAT/0", level.getTag().getAddressString());
        assertInstanceOf(FactoryIoTag.class, level.getTag());
        assertTrue(level.isReadable());
        assertFalse(level.isWritable());
        assertEquals(Set.of(PlcSubscriptionType.CHANGE_OF_STATE, PlcSubscriptionType.CYCLIC),
            level.getSupportedSubscriptionTypes());
        assertEquals("Level meter", level.getOptions().get("name").getString());
        assertEquals(fake.tag("Level meter").id(), level.getOptions().get("id").getString());
        assertFalse(level.getOptions().get("forced").getBoolean());
        assertFalse(level.getOptions().get("open-circuit").getBoolean());
        assertFalse(level.getOptions().get("short-circuit").getBoolean());
        assertTrue(level.getOptions().containsKey("forced-value"));
        assertFalse(level.isArray());
        assertTrue(level.getChildren().isEmpty());
        PlcBrowseItem fill = items.stream().filter(i -> i.getName().equals("Fill valve")).findFirst().orElseThrow();
        assertTrue(fill.isWritable());
    }

    @Test
    void browsedAddressesCanBeRead() throws Exception {
        for (PlcBrowseItem item : browse("*")) {
            String address = item.getTag().getAddressString();
            assertEquals(PlcResponseCode.OK, Plc.read(connection, address).getResponseCode(address), address);
        }
    }

    @Test
    void wildcardsFilter() throws Exception {
        assertEquals(Set.of("Start", "Start light"), names(browse("name:Start*")));
        assertEquals(Set.of("Start light"), names(browse("OUTPUT/name:Start*")));
        assertEquals(Set.of("Level meter"), names(browse("INPUT/FLOAT/0")));
        assertEquals(Set.of(), names(browse("INPUT/FLOAT/99")));
    }

    @Test
    void sceneChangesAreSeenOnTheNextBrowse() throws Exception {
        fake.removeTag("Level meter");
        fake.addTag("Pressure", 3, "Float", "Input", 1.5f);
        Set<String> names = names(browse("*"));
        assertFalse(names.contains("Level meter"));
        assertTrue(names.contains("Pressure"));
    }

    @Test
    void interceptorSelectsItems() throws Exception {
        PlcBrowseResponse response = connection.browseRequestBuilder().addQuery("q", "*").build()
            .executeWithInterceptor((name, query, item) -> item.isWritable()).get(5, TimeUnit.SECONDS);
        assertTrue(response.getValues("q").stream().allMatch(PlcBrowseItem::isWritable));
        assertEquals(11, response.getValues("q").size());
    }

    @Test
    void unreachableServerIsAQueryError() throws Exception {
        fake.failWith(500);
        PlcBrowseResponse response = connection.browseRequestBuilder().addQuery("q", "*").build().execute()
            .get(5, TimeUnit.SECONDS);
        assertEquals(PlcResponseCode.REMOTE_ERROR, response.getResponseCode("q"));
        assertTrue(response.getValues("q").isEmpty());
    }

    private static Set<String> names(List<PlcBrowseItem> items) {
        return items.stream().map(PlcBrowseItem::getName).collect(Collectors.toSet());
    }
}
