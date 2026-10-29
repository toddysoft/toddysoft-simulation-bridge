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

import com.toddysoft.simulationbridge.factoryio.driver.web.catalogue.Catalogue;
import com.toddysoft.simulationbridge.factoryio.driver.web.catalogue.TagInfo;
import com.toddysoft.simulationbridge.factoryio.driver.web.tag.Direction;
import com.toddysoft.simulationbridge.factoryio.driver.web.tag.FactoryIoQuery;
import com.toddysoft.simulationbridge.factoryio.driver.web.tag.FactoryIoTag;
import com.toddysoft.simulationbridge.factoryio.driver.web.tag.TagValues;
import org.apache.plc4x.java.api.messages.PlcBrowseItem;
import org.apache.plc4x.java.api.messages.PlcBrowseRequest;
import org.apache.plc4x.java.api.messages.PlcBrowseRequestInterceptor;
import org.apache.plc4x.java.api.model.PlcQuery;
import org.apache.plc4x.java.api.model.PlcTag;
import org.apache.plc4x.java.api.types.PlcResponseCode;
import org.apache.plc4x.java.api.types.PlcSubscriptionType;
import org.apache.plc4x.java.api.value.PlcValue;
import org.apache.plc4x.java.spi.drivers.messages.DefaultPlcBrowseItem;
import org.apache.plc4x.java.spi.drivers.messages.DefaultPlcBrowseResponse;
import org.apache.plc4x.java.spi.drivers.messages.items.DefaultPlcResponseItem;
import org.apache.plc4x.java.spi.drivers.messages.items.PlcResponseItem;
import org.apache.plc4x.java.spi.values.PlcBOOL;
import org.apache.plc4x.java.spi.values.PlcNull;
import org.apache.plc4x.java.spi.values.PlcSTRING;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Request handling shared by the Factory I/O connections (Web API and shared memory). */
public final class Requests {

    private Requests() {
    }

    /**
     * Resolves one tag of a request: echoes a code the request builder recorded (e.g. an address that
     * did not parse), refuses tags of other drivers, then resolves against the catalogue.
     */
    public static Catalogue.Resolution resolve(PlcResponseCode requestCode, PlcTag tag, Catalogue catalogue) {
        if (requestCode != PlcResponseCode.OK) {
            return new Catalogue.Resolution(null, requestCode, "rejected when the request was built");
        }
        if (!(tag instanceof FactoryIoTag factoryIoTag)) {
            return new Catalogue.Resolution(null, PlcResponseCode.INVALID_ADDRESS, "not a Factory I/O tag: " + tag);
        }
        return catalogue.resolve(factoryIoTag);
    }

    /** The same code for every tag, without values. */
    public static Map<String, PlcResponseItem<PlcValue>> readItems(Iterable<String> names, PlcResponseCode code) {
        Map<String, PlcResponseItem<PlcValue>> items = new LinkedHashMap<>();
        for (String name : names) {
            items.put(name, new DefaultPlcResponseItem<>(code, null));
        }
        return items;
    }

    /** Subscription types both drivers offer (by polling). */
    public static final Set<PlcSubscriptionType> SUBSCRIPTION_TYPES =
        Set.of(PlcSubscriptionType.CHANGE_OF_STATE, PlcSubscriptionType.CYCLIC);

    /**
     * Answers a browse request from a catalogue: per query, the matching tags in catalogue order,
     * kept if the interceptor (when given) returns {@code true}.
     */
    public static DefaultPlcBrowseResponse browse(PlcBrowseRequest request, PlcBrowseRequestInterceptor interceptor,
                                                  Catalogue catalogue) {
        Map<String, PlcResponseCode> codes = new LinkedHashMap<>();
        Map<String, List<PlcBrowseItem>> values = new LinkedHashMap<>();
        for (String queryName : request.getQueryNames()) {
            PlcQuery query = request.getQuery(queryName);
            List<PlcBrowseItem> items = new ArrayList<>();
            if (query instanceof FactoryIoQuery factoryIoQuery) {
                for (TagInfo info : catalogue.tags()) {
                    if (factoryIoQuery.matches(info)) {
                        PlcBrowseItem item = browseItem(info);
                        if (interceptor == null || interceptor.intercept(queryName, query, item)) {
                            items.add(item);
                        }
                    }
                }
                codes.put(queryName, PlcResponseCode.OK);
            } else {
                codes.put(queryName, PlcResponseCode.INVALID_ADDRESS);
            }
            values.put(queryName, items);
        }
        return new DefaultPlcBrowseResponse(request, codes, values);
    }

    /** A browse response with the same code and no items for every query. */
    public static DefaultPlcBrowseResponse browseFailed(PlcBrowseRequest request, PlcResponseCode code) {
        Map<String, PlcResponseCode> codes = new LinkedHashMap<>();
        Map<String, List<PlcBrowseItem>> values = new LinkedHashMap<>();
        for (String queryName : request.getQueryNames()) {
            codes.put(queryName, code);
            values.put(queryName, List.of());
        }
        return new DefaultPlcBrowseResponse(request, codes, values);
    }

    /**
     * One browse item: the tag's canonical address, its name, readable, writable for outputs, the
     * subscription types, and the options {@code name} plus, where the source has them (Web API),
     * {@code id}, {@code forced}, {@code forced-value}, {@code open-circuit} and {@code short-circuit}.
     */
    public static PlcBrowseItem browseItem(TagInfo info) {
        Map<String, PlcValue> options = new LinkedHashMap<>();
        options.put("name", new PlcSTRING(info.name() == null ? "" : info.name()));
        TagInfo.TagStatus status = info.status();
        if (status != null) {
            options.put("id", new PlcSTRING(info.id()));
            options.put("forced", new PlcBOOL(status.forced()));
            options.put("forced-value", status.forcedValue() == null ? new PlcNull()
                : TagValues.toPlcValue(info.type(), status.forcedValue()));
            options.put("open-circuit", new PlcBOOL(status.openCircuit()));
            options.put("short-circuit", new PlcBOOL(status.shortCircuit()));
        }
        return new DefaultPlcBrowseItem(info.tag(), info.name(), true, info.direction() == Direction.OUTPUT,
            SUBSCRIPTION_TYPES, false, List.of(), Map.of(), options);
    }

    /** The same code for every tag. */
    public static Map<String, PlcResponseCode> writeCodes(Iterable<String> names, PlcResponseCode code) {
        Map<String, PlcResponseCode> codes = new LinkedHashMap<>();
        for (String name : names) {
            codes.put(name, code);
        }
        return codes;
    }
}
