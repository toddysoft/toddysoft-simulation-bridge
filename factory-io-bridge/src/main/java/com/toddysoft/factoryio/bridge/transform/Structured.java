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

/** The structured steps offset, scale, round and invert, in that order (contracts/transformations.md). */
final class Structured {

    private Structured() {
    }

    /** Whether the transformation has any structured step (it may have only limits). */
    static boolean present(Transformation t) {
        return t.offset() != null || t.scale() != null || t.rounds() || t.inverts();
    }

    /** Applies the steps to a {@code Double} or {@code Boolean}. */
    static Object apply(Transformation t, Object x) {
        if (t.inverts()) {
            if (!(x instanceof Boolean b)) {
                throw new TransformException("invert needs a boolean, not " + x);
            }
            return !b;
        }
        if (!present(t)) {
            return x;
        }
        if (!(x instanceof Double value)) {
            throw new TransformException("offset, scale and round need a number, not " + x);
        }
        double result = value;
        if (t.offset() != null) {
            result += t.offset();
        }
        if (t.scale() != null) {
            Transformation.Scale s = t.scale();
            result = s.out1() + (result - s.in1()) * (s.out2() - s.out1()) / (s.in2() - s.in1());
        }
        if (t.rounds()) {
            result = Evaluator.roundHalfAwayFromZero(result);
        }
        if (!Double.isFinite(result)) {
            throw new TransformException("the result is not a finite number");
        }
        return result;
    }
}
