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

import com.toddysoft.factoryio.bridge.transform.Parser;
import com.toddysoft.factoryio.bridge.transform.TransformException;

/**
 * Structural rules of a transformation (contracts/transformations.md); the expression itself is checked
 * by the transformation compiler, except for its syntax.
 */
public final class TransformationRules {

    private TransformationRules() {
    }

    /** @throws ValidationException if the transformation is not well-formed */
    public static void validateStructure(Transformation t) {
        boolean structured = t.offset() != null || t.scale() != null || t.round() != null || t.invert() != null;
        if (t.isExpression() && structured) {
            throw ValidationException.invalid("a transformation is either an expression or offset/scale/round/invert, "
                + "not both");
        }
        if (t.isExpression() && t.expression().isBlank()) {
            throw ValidationException.invalid("the expression is empty");
        }
        if (t.isExpression()) {
            try {
                Parser.check(t.expression());
            } catch (TransformException e) {
                throw ValidationException.invalid("expression: " + e.getMessage());
            }
        }
        if (t.scale() != null && t.scale().in1() == t.scale().in2()) {
            throw ValidationException.invalid("scaling needs two different input points (both are " + t.scale().in1() + ")");
        }
        if (t.inverts() && (t.offset() != null || t.scale() != null || t.rounds())) {
            throw ValidationException.invalid("invert applies to booleans and cannot be combined with offset, scale or round");
        }
        if (t.limits() != null) {
            Transformation.Limits l = t.limits();
            if (l.min() == null && l.max() == null) {
                throw ValidationException.invalid("limits need a minimum, a maximum or both");
            }
            if (l.min() != null && l.max() != null && l.min() > l.max()) {
                throw ValidationException.invalid("the minimum " + l.min() + " is above the maximum " + l.max());
            }
            if (t.inverts()) {
                throw ValidationException.invalid("limits apply to numbers and cannot be combined with invert");
            }
        }
    }
}
