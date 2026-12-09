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

package com.toddysoft.simulationbridge.scene.oip;

import com.toddysoft.simulationbridge.model.IoList;
import com.toddysoft.simulationbridge.model.MappingConfig;
import com.toddysoft.simulationbridge.model.SceneTag;
import com.toddysoft.simulationbridge.model.TagRef;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Imports an I/O list over the one imported before, keeping the work done on it: every old tag is matched
 * to a new one (by name where the name is unique in both lists, otherwise by address), mappings follow
 * their tag's new address, and what changed is marked ({@code new}, {@code removed}, {@code renamed},
 * {@code addressChanged}, {@code typeChanged}) until acknowledged. A tag missing from the new list stays,
 * marked removed, with its mappings; nothing disappears silently. Pure functions, thread-safe.
 */
public final class Reimport {

    /**
     * @param ioList   the new I/O list
     * @param mappings all mappings, with scene addresses rewritten where tags moved
     * @param markers  how many tags carry each marker
     */
    public record Outcome(IoList ioList, List<MappingConfig> mappings, Map<String, Long> markers) {
    }

    private Reimport() {
    }

    /**
     * @param old      the I/O list imported before, or {@code null} for a first import (nothing is marked)
     * @param mappings the configuration's mappings
     * @param sceneId  the scene connection's id
     * @param parsed   the new file
     * @param path     where the new file came from
     */
    public static Outcome merge(IoList old, List<MappingConfig> mappings, String sceneId, IoListParser.Result parsed,
                                String path, Instant now) {
        if (old == null) {
            return new Outcome(new IoList(path, now, parsed.fileHash(), parsed.tags(), parsed.rejected()), mappings,
                Map.of());
        }
        List<SceneTag> fresh = parsed.tags();
        Map<String, Long> oldNames = counts(old.tags());
        Map<String, Long> newNames = counts(fresh);
        Map<String, SceneTag> newByName = fresh.stream().filter(t -> newNames.get(t.name()) == 1)
            .collect(Collectors.toMap(SceneTag::name, Function.identity()));
        Map<String, SceneTag> newByAddress = fresh.stream()
            .collect(Collectors.toMap(SceneTag::address, Function.identity()));

        // first by unique name, then by address, so a tag cannot take the place of one that moved by name
        Map<SceneTag, SceneTag> match = new IdentityHashMap<>();
        Set<SceneTag> taken = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        for (SceneTag o : old.tags()) {
            SceneTag n = oldNames.get(o.name()) == 1 ? newByName.get(o.name()) : null;
            if (n != null && taken.add(n)) {
                match.put(o, n);
            }
        }
        for (SceneTag o : old.tags()) {
            if (!match.containsKey(o)) {
                SceneTag n = newByAddress.get(o.address());
                if (n != null && taken.add(n)) {
                    match.put(o, n);
                }
            }
        }

        Map<String, String> moved = new HashMap<>();
        Map<SceneTag, SceneTag> marked = new IdentityHashMap<>();
        for (Map.Entry<SceneTag, SceneTag> e : match.entrySet()) {
            SceneTag o = e.getKey();
            SceneTag n = e.getValue();
            SceneTag.Previous previous = new SceneTag.Previous(o.name(), o.address(), o.type());
            String marker = !o.address().equals(n.address()) ? SceneTag.ADDRESS_CHANGED
                : !o.type().equals(n.type()) ? SceneTag.TYPE_CHANGED
                : !o.name().equals(n.name()) ? SceneTag.RENAMED : null;
            marked.put(n, marker == null ? n : n.withMarker(marker, previous));
            if (!o.address().equals(n.address())) {
                moved.put(o.address(), n.address());
            }
        }
        List<SceneTag> tags = new ArrayList<>();
        for (SceneTag n : fresh) {
            tags.add(marked.containsKey(n) ? marked.get(n) : n.withMarker(SceneTag.NEW, null));
        }
        Set<String> used = fresh.stream().map(SceneTag::address).collect(Collectors.toCollection(HashSet::new));
        for (SceneTag o : old.tags()) {
            if (match.containsKey(o)) {
                continue;
            }
            SceneTag removed = o.withMarker(SceneTag.REMOVED, o.isRemoved() ? o.previous() : null);
            if (used.contains(o.address())) {
                String placeholder = SceneTag.REMOVED_PREFIX + o.address();
                moved.put(o.address(), placeholder);
                removed = removed.withAddress(placeholder);
            }
            used.add(removed.address());
            tags.add(removed);
        }

        List<MappingConfig> rewritten = mappings.stream().map(m -> {
            TagRef source = follow(m.source(), sceneId, moved);
            TagRef target = follow(m.target(), sceneId, moved);
            return source == m.source() && target == m.target() ? m
                : new MappingConfig(m.id(), source, target, m.enabled(), m.transformation());
        }).toList();
        IoList list = new IoList(path, now, parsed.fileHash(), tags, parsed.rejected());
        return new Outcome(list, rewritten, markers(tags));
    }

    /** Clears the markers of the given addresses (all if {@code null}); removed tags stay removed. */
    public static IoList acknowledge(IoList list, Collection<String> addresses) {
        List<SceneTag> tags = list.tags().stream()
            .map(t -> t.marker() == null || t.isRemoved() || (addresses != null && !addresses.contains(t.address()))
                ? t : t.withMarker(null, null))
            .toList();
        return new IoList(list.path(), list.importedAt(), list.fileHash(), tags, list.rejected());
    }

    /** How many tags carry each marker. */
    public static Map<String, Long> markers(List<SceneTag> tags) {
        return tags.stream().filter(t -> t.marker() != null)
            .collect(Collectors.groupingBy(SceneTag::marker, TreeMap::new, Collectors.counting()));
    }

    private static TagRef follow(TagRef ref, String sceneId, Map<String, String> moved) {
        if (!ref.connectionId().equals(sceneId)) {
            return ref;
        }
        String address = moved.get(ref.address());
        return address == null ? ref : new TagRef(sceneId, address);
    }

    private static Map<String, Long> counts(List<SceneTag> tags) {
        return tags.stream().collect(Collectors.groupingBy(SceneTag::name, Collectors.counting()));
    }
}
