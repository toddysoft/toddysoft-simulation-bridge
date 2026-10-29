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
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * The last imported I/O list of an OIP scene: its tags and the rows that could not be imported.
 *
 * @param path       the file it was imported from (absolute), or the uploaded file's name
 * @param importedAt when it was imported
 * @param fileHash   {@code sha256:<hex>} of the imported bytes, used to notice a changed file
 * @param tags       the scene's tags, in the file's order (tags marked removed included)
 * @param rejected   rows that were not imported; stored only when there are any
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record IoList(String path, Instant importedAt, String fileHash, List<SceneTag> tags,
                     @JsonInclude(JsonInclude.Include.NON_EMPTY) List<RejectedRow> rejected) {

    public IoList {
        tags = tags == null ? List.of() : List.copyOf(tags);
        rejected = rejected == null ? List.of() : List.copyOf(rejected);
    }

    public Optional<SceneTag> tag(String address) {
        return tags.stream().filter(t -> t.address().equals(address)).findFirst();
    }
}
