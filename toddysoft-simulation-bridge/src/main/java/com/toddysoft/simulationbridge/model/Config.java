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

package com.toddysoft.simulationbridge.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The whole configuration ({@code config.json}): connections, tags added by address, mappings and the
 * bridge's paused flag. Immutable; every change returns a new configuration.
 */
public record Config(int version, boolean paused, List<ConnectionConfig> connections, List<AddedTag> tags,
                     List<MappingConfig> mappings) {

    public static final int VERSION = 1;

    public Config {
        connections = connections == null ? List.of() : List.copyOf(connections);
        tags = tags == null ? List.of() : List.copyOf(tags);
        mappings = mappings == null ? List.of() : List.copyOf(mappings);
    }

    public static Config empty() {
        return new Config(VERSION, false, List.of(), List.of(), List.of());
    }

    public Optional<ConnectionConfig> connection(String id) {
        return connections.stream().filter(c -> c.id().equals(id)).findFirst();
    }

    public Optional<ConnectionConfig> scene() {
        return connections.stream().filter(c -> c.role() == Role.SCENE).findFirst();
    }

    public Optional<MappingConfig> mapping(String id) {
        return mappings.stream().filter(m -> m.id().equals(id)).findFirst();
    }

    /** Mappings that use the connection as source or target. */
    public List<MappingConfig> mappingsOf(String connectionId) {
        return mappings.stream().filter(m -> m.source().connectionId().equals(connectionId)
            || m.target().connectionId().equals(connectionId)).toList();
    }

    public Config withPaused(boolean newPaused) {
        return new Config(version, newPaused, connections, tags, mappings);
    }

    /** Adds the connection, or replaces the one with the same id. */
    public Config withConnection(ConnectionConfig connection) {
        List<ConnectionConfig> list = new ArrayList<>(connections);
        int index = -1;
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id().equals(connection.id())) {
                index = i;
            }
        }
        if (index >= 0) {
            list.set(index, connection);
        } else {
            list.add(connection);
        }
        return new Config(version, paused, list, tags, mappings);
    }

    /** Removes the connection with its added tags and its mappings. */
    public Config withoutConnection(String connectionId) {
        return new Config(version, paused,
            connections.stream().filter(c -> !c.id().equals(connectionId)).toList(),
            tags.stream().filter(t -> !t.connectionId().equals(connectionId)).toList(),
            mappings.stream().filter(m -> !m.source().connectionId().equals(connectionId)
                && !m.target().connectionId().equals(connectionId)).toList());
    }

    public Config withTag(AddedTag tag) {
        List<AddedTag> list = new ArrayList<>(tags);
        list.add(tag);
        return new Config(version, paused, connections, list, mappings);
    }

    public Config withoutTag(TagRef ref) {
        return new Config(version, paused, connections,
            tags.stream().filter(t -> !t.ref().equals(ref)).toList(), mappings);
    }

    /** Adds the mapping, or replaces the one with the same id. */
    public Config withMapping(MappingConfig mapping) {
        List<MappingConfig> list = new ArrayList<>(mappings);
        int index = -1;
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id().equals(mapping.id())) {
                index = i;
            }
        }
        if (index >= 0) {
            list.set(index, mapping);
        } else {
            list.add(mapping);
        }
        return new Config(version, paused, connections, tags, list);
    }

    public Config withoutMapping(String mappingId) {
        return new Config(version, paused, connections, tags,
            mappings.stream().filter(m -> !m.id().equals(mappingId)).toList());
    }
}
