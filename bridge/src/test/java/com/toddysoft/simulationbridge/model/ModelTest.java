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

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Configuration rules for connections, tags and mappings (structure only; runtime rules are the engine's). */
class ModelTest {

    private static ConnectionConfig plc(String name) {
        return ConnectionConfig.create(name, Role.PLC, "memory://" + name);
    }

    private static ConnectionConfig scene() {
        return ConnectionConfig.create("Scene", Role.SCENE, "factory-io-web://localhost");
    }

    @Test
    void defaults() {
        ConnectionConfig plc = plc("A");
        assertEquals(50, plc.pollIntervalMs());
        assertNull(plc.runStateTag());
        assertTrue(plc.browse());
        // the scene's defaults are the simulator's, applied by the configuration
        assertNull(scene().pollIntervalMs());
        ConnectionConfig scene = Config.empty().withConnection(scene()).scene().orElseThrow();
        assertEquals(17, scene.pollIntervalMs());
        assertEquals("INPUT/BIT/496", scene.runStateTag());
        assertNotEquals(plc.id(), plc("A").id(), "ids are generated");
        assertTrue(plc.id().matches("[0-9a-f-]{36}"), plc.id());
    }

    @Test
    void objectsAreImmutableCopies() {
        ConnectionConfig a = plc("A");
        ConnectionConfig b = a.withName("B");
        assertEquals("A", a.name());
        assertEquals("B", b.name());
        assertEquals(a.id(), b.id());
    }

    @Test
    void connectionRules() {
        assertInvalid(Config.empty().withConnection(plc("")), "name");
        assertInvalid(Config.empty().withConnection(plc("x".repeat(65))), "64");
        assertInvalid(Config.empty().withConnection(plc("A")).withConnection(plc("A")), "unique");
        assertInvalid(Config.empty().withConnection(scene()).withConnection(scene().withName("Scene 2")), "scene");
        assertInvalid(Config.empty().withConnection(plc("A").withPollIntervalMs(0)), "1-60000");
        assertInvalid(Config.empty().withConnection(plc("A").withPollIntervalMs(60_001)), "1-60000");
        assertInvalid(Config.empty().withConnection(plc("A").withRunStateTag("X")), "scene");
        assertInvalid(Config.empty().withConnection(plc("A").withConnectionString(" ")), "connection string");
        ConfigValidator.validate(Config.empty().withConnection(scene()).withConnection(plc("A")).withConnection(plc("B")));
    }

    @Test
    void tagsMayBeAddedOnPlcConnectionsOnly() {
        ConnectionConfig s = scene();
        ConnectionConfig a = plc("A");
        Config base = Config.empty().withConnection(s).withConnection(a);
        ConfigValidator.validate(base.withTag(new AddedTag(a.id(), "level:REAL")));
        assertInvalid(base.withTag(new AddedTag(s.id(), "INPUT/BIT/0")), "browsing");
        assertInvalid(base.withTag(new AddedTag("nope", "x:BOOL")), "connection");
        assertInvalid(base.withTag(new AddedTag(a.id(), "x:BOOL")).withTag(new AddedTag(a.id(), "x:BOOL")), "twice");
    }

    @Test
    void mappingRules() {
        ConnectionConfig a = plc("A");
        ConnectionConfig b = plc("B");
        ConnectionConfig c = plc("C");
        Config base = Config.empty().withConnection(a).withConnection(b).withConnection(c);
        MappingConfig ab = MappingConfig.create(new TagRef(a.id(), "x:BOOL"), new TagRef(b.id(), "y:BOOL"));
        ConfigValidator.validate(base.withMapping(ab));
        assertInvalid(base.withMapping(MappingConfig.create(new TagRef(a.id(), "x:BOOL"), new TagRef(a.id(), "z:BOOL"))),
            "different connections");
        assertInvalid(base.withMapping(MappingConfig.create(new TagRef("nope", "x:BOOL"), new TagRef(b.id(), "y:BOOL"))),
            "connection");
        // One source per target.
        assertInvalid(base.withMapping(ab).withMapping(MappingConfig.create(new TagRef(c.id(), "q:BOOL"),
            new TagRef(b.id(), "y:BOOL"))), "already has a source");
        // Fan-out is fine; a chain too; a loop is not.
        MappingConfig bc = MappingConfig.create(new TagRef(b.id(), "y:BOOL"), new TagRef(c.id(), "w:BOOL"));
        Config chain = base.withMapping(ab).withMapping(bc)
            .withMapping(MappingConfig.create(new TagRef(a.id(), "x:BOOL"), new TagRef(c.id(), "v:BOOL")));
        ConfigValidator.validate(chain);
        assertInvalid(chain.withMapping(MappingConfig.create(new TagRef(c.id(), "w:BOOL"), new TagRef(a.id(), "x:BOOL"))),
            "loop");
    }

    @Test
    void removingAConnectionRemovesItsMappingsAndTags() {
        ConnectionConfig a = plc("A");
        ConnectionConfig b = plc("B");
        Config config = Config.empty().withConnection(a).withConnection(b)
            .withTag(new AddedTag(a.id(), "x:BOOL"))
            .withMapping(MappingConfig.create(new TagRef(a.id(), "x:BOOL"), new TagRef(b.id(), "y:BOOL")));
        assertEquals(1, config.mappingsOf(a.id()).size());
        Config without = config.withoutConnection(a.id());
        assertEquals(List.of(b), without.connections());
        assertTrue(without.mappings().isEmpty());
        assertTrue(without.tags().isEmpty());
    }

    private static void assertInvalid(Config config, String messagePart) {
        ValidationException e = assertThrows(ValidationException.class, () -> ConfigValidator.validate(config));
        assertTrue(e.getMessage().contains(messagePart), e.getMessage());
    }
}
