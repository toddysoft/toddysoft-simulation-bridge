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
import org.apache.plc4x.java.api.model.PlcTag;
import org.apache.plc4x.java.api.types.PlcValueType;
import org.apache.plc4x.java.spi.drivers.model.ArrayNotationParser;

import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A Factory I/O tag address, shared by the Web API and the shared-memory driver.
 *
 * <p>Two forms (see the driver README):
 * <ul>
 *   <li>{@code <INPUT|OUTPUT>/<BIT|INT|FLOAT>/<address>}, e.g. {@code INPUT/FLOAT/0}; direction and type
 *       are case-insensitive, addresses are 0-511 for bits and 0-255 for ints and floats;</li>
 *   <li>{@code [<INPUT|OUTPUT>/]name:<tag name>}, e.g. {@code name:Level meter}; the name is compared
 *       case-sensitively after trimming surrounding spaces, and resolved per request.</li>
 * </ul>
 * Either form may end with the option {@code {mode: normal|force|release|always-on|always-off}}
 * (quotes around the word are allowed, as in PLC4X's tag options). Arrays are not supported.
 *
 * <p>Instances are immutable and compare equal when their canonical address strings are equal.
 */
public final class FactoryIoTag implements PlcTag {

    static final String EXPECTED_FORM = "<INPUT|OUTPUT>/<BIT|INT|FLOAT>/<address> or [<INPUT|OUTPUT>/]name:<tag name>,"
        + " optionally followed by {mode: normal|force|release|always-on|always-off}";

    private static final Pattern OPTIONS_PATTERN =
        Pattern.compile("\\s*\\{\\s*mode\\s*:\\s*(?<quote>['\"]?)(?<mode>[A-Za-z-]+)\\k<quote>\\s*}$");
    private static final Pattern ADDRESS_PATTERN =
        Pattern.compile("^(?<direction>[A-Za-z]+)/(?<type>[A-Za-z]+)/(?<address>\\d{1,9})$");
    private static final Pattern NAME_PATTERN =
        Pattern.compile("^(?:(?<direction>[A-Za-z]+)/)?name:(?<name>[^{]*)$");

    private final Direction direction;
    private final TagType type;
    private final int address;
    private final String name;
    private final Mode mode;
    private final String canonical;

    private FactoryIoTag(Direction direction, TagType type, int address, String name, Mode mode) {
        this.direction = direction;
        this.type = type;
        this.address = address;
        this.name = name;
        this.mode = mode;
        this.canonical = render();
    }

    /** A tag by direction, type and address. */
    public static FactoryIoTag of(Direction direction, TagType type, int address) {
        Objects.requireNonNull(direction, "direction");
        Objects.requireNonNull(type, "type");
        if (address < 0 || address >= type.addressCount()) {
            throw new IllegalArgumentException(type + " addresses are 0-" + (type.addressCount() - 1) + ": " + address);
        }
        return new FactoryIoTag(direction, type, address, null, Mode.NORMAL);
    }

    /**
     * Parses an address string.
     *
     * @throws PlcInvalidTagException if the string is not a valid address; the message names it
     */
    public static FactoryIoTag of(String tagAddress) throws PlcInvalidTagException {
        if (tagAddress == null) {
            throw new PlcInvalidTagException("null");
        }
        String base = tagAddress;
        Mode mode = Mode.NORMAL;
        int brace = tagAddress.indexOf('{');
        if (brace >= 0) {
            Matcher options = OPTIONS_PATTERN.matcher(tagAddress);
            if (!options.find() || options.start() > brace) {
                throw new PlcInvalidTagException("Invalid address '" + tagAddress
                    + "': the only option is {mode: normal|force|release|always-on|always-off}");
            }
            String keyword = options.group("mode");
            mode = Mode.parse(keyword).orElseThrow(() -> new PlcInvalidTagException("Invalid address '" + tagAddress
                + "': unknown mode '" + keyword + "', expected normal, force, release, always-on or always-off"));
            base = tagAddress.substring(0, options.start());
        }

        Matcher byAddress = ADDRESS_PATTERN.matcher(base);
        if (byAddress.matches()) {
            Direction direction = direction(byAddress.group("direction"), tagAddress);
            TagType type = TagType.parse(byAddress.group("type"))
                .orElseThrow(() -> ArrayNotationParser.invalidAddress(tagAddress, EXPECTED_FORM));
            int address = Integer.parseInt(byAddress.group("address"));
            if (address >= type.addressCount()) {
                throw new PlcInvalidTagException("Invalid address '" + tagAddress + "': " + type + " addresses are 0-"
                    + (type.addressCount() - 1));
            }
            return new FactoryIoTag(direction, type, address, null, mode);
        }

        Matcher byName = NAME_PATTERN.matcher(base);
        if (byName.matches()) {
            String directionKeyword = byName.group("direction");
            Direction direction = directionKeyword == null ? null : direction(directionKeyword, tagAddress);
            String name = byName.group("name").strip();
            if (name.isEmpty()) {
                throw new PlcInvalidTagException("Invalid address '" + tagAddress + "': the tag name is empty");
            }
            return new FactoryIoTag(direction, null, -1, name, mode);
        }

        throw ArrayNotationParser.invalidAddress(tagAddress, EXPECTED_FORM);
    }

    /** Whether {@link #of(String)} accepts the string. */
    public static boolean matches(String tagAddress) {
        try {
            of(tagAddress);
            return true;
        } catch (PlcInvalidTagException e) {
            return false;
        }
    }

    private static Direction direction(String keyword, String tagAddress) {
        return Direction.parse(keyword).orElseThrow(() -> ArrayNotationParser.invalidAddress(tagAddress, EXPECTED_FORM));
    }

    /** The direction; {@code null} for a name without direction qualifier. */
    public Direction getDirection() {
        return direction;
    }

    /** The type; {@code null} for the name form (known only once the name is resolved). */
    public TagType getType() {
        return type;
    }

    /** The address; {@code -1} for the name form. */
    public int getAddress() {
        return address;
    }

    /** The trimmed tag name for the name form, otherwise {@code null}. */
    public String getName() {
        return name;
    }

    /** Whether this tag is addressed by name. */
    public boolean isByName() {
        return name != null;
    }

    public Mode getMode() {
        return mode;
    }

    /** {@code BOOL}, {@code DINT} or {@code REAL}; {@code NULL} for the name form. */
    @Override
    public PlcValueType getPlcValueType() {
        return type == null ? PlcValueType.NULL : type.plcValueType();
    }

    /** The canonical form, which {@link #of(String)} parses back into an equal tag. */
    @Override
    public String getAddressString() {
        return canonical;
    }

    private String render() {
        StringBuilder sb = new StringBuilder();
        if (name == null) {
            sb.append(direction).append('/').append(type).append('/').append(address);
        } else {
            if (direction != null) {
                sb.append(direction).append('/');
            }
            sb.append("name:").append(name);
        }
        if (mode != Mode.NORMAL) {
            sb.append("{mode: ").append(mode.keyword()).append('}');
        }
        return sb.toString();
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof FactoryIoTag other && canonical.equals(other.canonical);
    }

    @Override
    public int hashCode() {
        return canonical.hashCode();
    }

    @Override
    public String toString() {
        return canonical;
    }
}
