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

/**
 * A mapping's optional transformation (contracts/transformations.md): either an {@code expression}, or
 * the structured steps {@code offset}, {@code scale}, {@code round}, {@code invert}; then optional
 * {@code limits}. Unset parts are {@code null}.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record Transformation(Double offset, Scale scale, Boolean round, Boolean invert, String expression,
                             Limits limits) {

    /** Linear scaling through two points: {@code in1 → out1}, {@code in2 → out2}. */
    public record Scale(double in1, double out1, double in2, double out2) {
    }

    /** Lower and/or upper limit; {@code null} means none on that side. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Limits(Double min, Double max) {
    }

    public static Transformation expression(String expression) {
        return new Transformation(null, null, null, null, expression, null);
    }

    @JsonIgnore
    public boolean isExpression() {
        return expression != null;
    }

    @JsonIgnore
    public boolean rounds() {
        return Boolean.TRUE.equals(round);
    }

    @JsonIgnore
    public boolean inverts() {
        return Boolean.TRUE.equals(invert);
    }

    public Transformation withLimits(Limits newLimits) {
        return new Transformation(offset, scale, round, invert, expression, newLimits);
    }
}
