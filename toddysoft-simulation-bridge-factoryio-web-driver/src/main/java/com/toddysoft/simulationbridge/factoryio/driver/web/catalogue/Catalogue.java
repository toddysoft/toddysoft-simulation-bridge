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

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * An immutable snapshot of a scene's tags with lookups by address, name and id. Safe to share
 * between threads.
 */
public final class Catalogue {

    private record Identity(Direction direction, TagType type, int address) {
    }

    /**
     * The outcome of resolving a tag address against a catalogue.
     *
     * @param tag     the resolved entry, or {@code null} if the code is not OK
     * @param code    {@code OK}, {@code NOT_FOUND} or {@code INVALID_ADDRESS} (ambiguous name)
     * @param message why it failed, {@code null} on success
     */
    public record Resolution(TagInfo tag, PlcResponseCode code, String message) {
    }

    private final List<TagInfo> tags;
    private final Map<Identity, TagInfo> byIdentity = new HashMap<>();
    private final Map<String, List<TagInfo>> byName = new HashMap<>();
    private final Map<String, TagInfo> byId = new LinkedHashMap<>();

    public Catalogue(List<TagInfo> tags) {
        this.tags = List.copyOf(tags);
        for (TagInfo tag : this.tags) {
            byIdentity.putIfAbsent(new Identity(tag.direction(), tag.type(), tag.address()), tag);
            byId.putIfAbsent(tag.id(), tag);
            if (tag.name() != null && !tag.name().isBlank()) {
                byName.computeIfAbsent(tag.name().strip(), n -> new ArrayList<>()).add(tag);
            }
        }
    }

    /** An empty catalogue (no scene). */
    public static Catalogue empty() {
        return new Catalogue(List.of());
    }

    /** All tags in the order the source reported them. */
    public List<TagInfo> tags() {
        return tags;
    }

    public int size() {
        return tags.size();
    }

    public Optional<TagInfo> byId(String id) {
        return Optional.ofNullable(byId.get(id));
    }

    /** Looks up a tag by its identity. */
    public Optional<TagInfo> byAddress(Direction direction, TagType type, int address) {
        return Optional.ofNullable(byIdentity.get(new Identity(direction, type, address)));
    }

    /**
     * Resolves an address: by identity for the address form; by trimmed, case-sensitive name
     * (filtered by direction if given) for the name form.
     */
    public Resolution resolve(FactoryIoTag tag) {
        if (!tag.isByName()) {
            TagInfo info = byIdentity.get(new Identity(tag.getDirection(), tag.getType(), tag.getAddress()));
            return info != null
                ? new Resolution(info, PlcResponseCode.OK, null)
                : new Resolution(null, PlcResponseCode.NOT_FOUND, "no tag " + tag.getAddressString() + " in the scene");
        }
        List<TagInfo> candidates = byName.getOrDefault(tag.getName(), Collections.emptyList()).stream()
            .filter(info -> tag.getDirection() == null || info.direction() == tag.getDirection())
            .toList();
        if (candidates.isEmpty()) {
            return new Resolution(null, PlcResponseCode.NOT_FOUND, "no tag named '" + tag.getName() + "'"
                + (tag.getDirection() == null ? "" : " with direction " + tag.getDirection()) + " in the scene");
        }
        if (candidates.size() > 1) {
            return new Resolution(null, PlcResponseCode.INVALID_ADDRESS, "ambiguous name '" + tag.getName()
                + "', candidates: " + candidates.stream().map(TagInfo::canonicalAddress).collect(Collectors.joining(", ")));
        }
        return new Resolution(candidates.getFirst(), PlcResponseCode.OK, null);
    }
}
