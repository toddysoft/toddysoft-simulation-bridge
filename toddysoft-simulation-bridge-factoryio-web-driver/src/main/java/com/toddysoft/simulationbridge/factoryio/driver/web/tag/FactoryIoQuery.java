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

import java.util.regex.Pattern;

/**
 * A browse query: {@code *} for all tags, an address for one tag, or a name with the wildcards
 * {@code *} and {@code ?} (e.g. {@code name:Start*}, {@code OUTPUT/name:*light}). Names are matched
 * case-sensitively after trimming, like addresses.
 */
public final class FactoryIoQuery implements PlcQuery {

    private final String query;
    private final FactoryIoTag tag;
    private final Pattern namePattern;

    private FactoryIoQuery(String query, FactoryIoTag tag, Pattern namePattern) {
        this.query = query;
        this.tag = tag;
        this.namePattern = namePattern;
    }

    /**
     * Parses a query.
     *
     * @throws PlcInvalidTagException if it is neither {@code *} nor a valid address
     */
    public static FactoryIoQuery of(String query) throws PlcInvalidTagException {
        if ("*".equals(query == null ? null : query.strip())) {
            return new FactoryIoQuery("*", null, null);
        }
        FactoryIoTag tag = FactoryIoTag.of(query);
        Pattern namePattern = tag.isByName() ? glob(tag.getName()) : null;
        return new FactoryIoQuery(query, tag, namePattern);
    }

    private static Pattern glob(String name) {
        StringBuilder regex = new StringBuilder();
        StringBuilder literal = new StringBuilder();
        for (char c : name.toCharArray()) {
            if (c == '*' || c == '?') {
                if (!literal.isEmpty()) {
                    regex.append(Pattern.quote(literal.toString()));
                    literal.setLength(0);
                }
                regex.append(c == '*' ? ".*" : ".");
            } else {
                literal.append(c);
            }
        }
        if (!literal.isEmpty()) {
            regex.append(Pattern.quote(literal.toString()));
        }
        return Pattern.compile(regex.toString(), Pattern.DOTALL);
    }

    /** Whether the catalogue entry is selected by this query. */
    public boolean matches(TagInfo info) {
        if (tag == null) {
            return true;
        }
        if (!tag.isByName()) {
            return tag.getDirection() == info.direction() && tag.getType() == info.type()
                && tag.getAddress() == info.address();
        }
        if (tag.getDirection() != null && tag.getDirection() != info.direction()) {
            return false;
        }
        return info.name() != null && namePattern.matcher(info.name().strip()).matches();
    }

    @Override
    public String getQueryString() {
        return query;
    }

    @Override
    public String toString() {
        return query;
    }
}
