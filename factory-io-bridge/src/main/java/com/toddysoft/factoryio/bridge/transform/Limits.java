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
package com.toddysoft.factoryio.bridge.transform;

import com.toddysoft.factoryio.bridge.model.Transformation;

/** Configured limits: values outside are clamped and reported (FR-011a). */
final class Limits {

    /** A value after the limits; {@code limited} says which limit applied, else {@code null}. */
    record Result(Object value, String limited) {
    }

    private Limits() {
    }

    static Result apply(Transformation.Limits limits, Object value) {
        if (limits == null) {
            return new Result(value, null);
        }
        if (!(value instanceof Double d)) {
            throw new TransformException("limits need a number, not " + value);
        }
        if (limits.min() != null && d < limits.min()) {
            return new Result(limits.min(), "limited to the minimum " + plain(limits.min()) + " (was " + plain(d) + ")");
        }
        if (limits.max() != null && d > limits.max()) {
            return new Result(limits.max(), "limited to the maximum " + plain(limits.max()) + " (was " + plain(d) + ")");
        }
        return new Result(d, null);
    }

    static String plain(double value) {
        return value == Math.rint(value) && Math.abs(value) < 1e15 ? Long.toString((long) value) : Double.toString(value);
    }
}
