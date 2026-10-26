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

package com.toddysoft.factoryio.bridge.state;

import java.util.List;

/**
 * A tag of a connection as the UI lists it.
 *
 * @param address   the identity on its connection
 * @param name      browse name (scene: Factory I/O tag name), or {@code null}
 * @param valueType PLC4X value type name, or {@code null} if unknown
 * @param origin    {@code browsed} or {@code added}
 * @param path      browse names from the top down to this tag (one name for a top-level tag), or {@code null} if
 *                  not browsed
 * @param array     browsed as an array: the UI offers its elements (if listed) instead of the array
 */
public record TagInfo(String address, String name, String valueType, boolean readable, boolean writable, String origin,
                      List<String> path, boolean array) {

    public TagInfo {
        path = path == null ? null : List.copyOf(path);
    }

    public static final String BROWSED = "browsed";
    public static final String ADDED = "added";
}
