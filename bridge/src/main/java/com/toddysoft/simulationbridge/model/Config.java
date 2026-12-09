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

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The whole configuration ({@code config.json}): the simulator, connections, tags added by address, the
 * scene's imported I/O list (OIP), mappings, the watchdog and the bridge's paused flag. Immutable; every
 * change returns a new configuration.
 *
 * <p>The scene connection gets the simulator's defaults (poll interval, run-state tag) where it does not
 * set them.
 *
 * @param simulator {@code null} only while a version-1 file is read (see {@link #upgraded()})
 * @param watchdog  {@code null} for the simulator's default ({@link #watchdogOrDefault()})
 * @param ioList    the scene's imported tags (OIP only), or {@code null}
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record Config(int version, SimulatorType simulator, boolean paused, Watchdog watchdog,
                     List<ConnectionConfig> connections, List<AddedTag> tags, IoList ioList,
                     List<MappingConfig> mappings) {

    public static final int VERSION = 2;

    public Config {
        SimulatorType defaults = simulator == null ? SimulatorType.FACTORY_IO : simulator;
        connections = connections == null ? List.of() : connections.stream()
            .map(c -> c.role() == Role.SCENE ? c.withSceneDefaults(defaults) : c).toList();
        tags = tags == null ? List.of() : List.copyOf(tags);
        mappings = mappings == null ? List.of() : List.copyOf(mappings);
    }

    public static Config empty() {
        return new Config(VERSION, SimulatorType.FACTORY_IO, false, null, List.of(), List.of(), null, List.of());
    }

    /**
     * A version-1 configuration (written before simulators existed) as version 2: a Factory I/O
     * configuration. Other versions are returned unchanged.
     */
    public Config upgraded() {
        if (version != 1) {
            return this;
        }
        return new Config(VERSION, simulator == null ? SimulatorType.FACTORY_IO : simulator, paused, watchdog,
            connections, tags, ioList, mappings);
    }

    /** The watchdog setting, or the simulator's default if the configuration does not set one. */
    public Watchdog watchdogOrDefault() {
        return watchdog != null ? watchdog : Watchdog.defaultFor(simulator == null ? SimulatorType.FACTORY_IO : simulator);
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

    public Config withSimulator(SimulatorType newSimulator) {
        return new Config(version, newSimulator, paused, watchdog, connections, tags, ioList, mappings);
    }

    public Config withWatchdog(Watchdog newWatchdog) {
        return new Config(version, simulator, paused, newWatchdog, connections, tags, ioList, mappings);
    }

    public Config withIoList(IoList newIoList) {
        return new Config(version, simulator, paused, watchdog, connections, tags, newIoList, mappings);
    }

    public Config withPaused(boolean newPaused) {
        return new Config(version, simulator, newPaused, watchdog, connections, tags, ioList, mappings);
    }

    public Config withConnections(List<ConnectionConfig> newConnections) {
        return new Config(version, simulator, paused, watchdog, newConnections, tags, ioList, mappings);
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
        return withConnections(list);
    }

    /** Removes the connection with its added tags and its mappings. */
    public Config withoutConnection(String connectionId) {
        return new Config(version, simulator, paused, watchdog,
            connections.stream().filter(c -> !c.id().equals(connectionId)).toList(),
            tags.stream().filter(t -> !t.connectionId().equals(connectionId)).toList(), ioList,
            mappings.stream().filter(m -> !m.source().connectionId().equals(connectionId)
                && !m.target().connectionId().equals(connectionId)).toList());
    }

    public Config withTag(AddedTag tag) {
        List<AddedTag> list = new ArrayList<>(tags);
        list.add(tag);
        return new Config(version, simulator, paused, watchdog, connections, list, ioList, mappings);
    }

    public Config withoutTag(TagRef ref) {
        return new Config(version, simulator, paused, watchdog, connections,
            tags.stream().filter(t -> !t.ref().equals(ref)).toList(), ioList, mappings);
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
        return withMappings(list);
    }

    public Config withMappings(List<MappingConfig> newMappings) {
        return new Config(version, simulator, paused, watchdog, connections, tags, ioList, newMappings);
    }

    public Config withoutMapping(String mappingId) {
        return withMappings(mappings.stream().filter(m -> !m.id().equals(mappingId)).toList());
    }
}
