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

package com.toddysoft.factoryio.bridge.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.Objects;
import java.util.UUID;

/**
 * A configured mapping: the source tag's values are written to the target tag (data-model.md "Mapping").
 *
 * @param enabled        default true
 * @param transformation optional, see {@link Transformation}
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record MappingConfig(String id, TagRef source, TagRef target, Boolean enabled, Transformation transformation) {

    public MappingConfig {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(target, "target");
        if (enabled == null) {
            enabled = Boolean.TRUE;
        }
    }

    public static MappingConfig create(TagRef source, TagRef target) {
        return new MappingConfig(UUID.randomUUID().toString(), source, target, true, null);
    }

    @JsonIgnore
    public boolean isEnabled() {
        return enabled;
    }

    public MappingConfig withEnabled(boolean newEnabled) {
        return new MappingConfig(id, source, target, newEnabled, transformation);
    }

    public MappingConfig withTransformation(Transformation newTransformation) {
        return new MappingConfig(id, source, target, enabled, newTransformation);
    }
}
