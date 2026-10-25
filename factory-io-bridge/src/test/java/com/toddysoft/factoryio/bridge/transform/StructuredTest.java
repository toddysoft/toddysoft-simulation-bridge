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
import com.toddysoft.factoryio.bridge.model.Transformation.Limits;
import com.toddysoft.factoryio.bridge.model.Transformation.Scale;
import com.toddysoft.factoryio.bridge.model.TransformationRules;
import com.toddysoft.factoryio.bridge.model.ValidationException;
import com.toddysoft.factoryio.bridge.values.TypeClass;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The structured form and limits of contracts/transformations.md. */
class StructuredTest {

    private static final Scale VOLTS_TO_S7 = new Scale(0, 0, 10, 27648);

    private static Transformations.Outcome apply(Transformation t, Object x) {
        Transformations.validate(t, null);
        return Transformations.compile(t).apply(x);
    }

    private static Transformation t(Double offset, Scale scale, Boolean round, Boolean invert, Limits limits) {
        return new Transformation(offset, scale, round, invert, null, limits);
    }

    @Test
    void offset() {
        assertEquals(15.0, apply(t(5.0, null, null, null, null), 10).value());
        assertEquals(-2.5, apply(t(-5.0, null, null, null, null), 2.5f).value());
    }

    @Test
    void scale() {
        assertEquals(13824.0, apply(t(null, VOLTS_TO_S7, null, null, null), 5.0).value());
        assertEquals(0.0, apply(t(null, VOLTS_TO_S7, null, null, null), 0).value());
        assertEquals(27648.0, apply(t(null, VOLTS_TO_S7, null, null, null), 10).value());
        // Extrapolates outside the points.
        assertEquals(30412.8, (double) apply(t(null, VOLTS_TO_S7, null, null, null), 11).value(), 1e-9);
        assertEquals(-2764.8, (double) apply(t(null, VOLTS_TO_S7, null, null, null), -1).value(), 1e-9);
        // Reverse direction: 0–27648 → 0–10.
        assertEquals(5.0, apply(t(null, new Scale(0, 0, 27648, 10), null, null, null), 13824).value());
    }

    @Test
    void round() {
        assertEquals(13852.0, apply(t(null, VOLTS_TO_S7, true, null, null), 5.01).value());
        assertEquals(1.0, apply(t(null, null, true, null, null), 0.5).value());
        assertEquals(-1.0, apply(t(null, null, true, null, null), -0.5).value());
        assertEquals(2.0, apply(t(null, null, true, null, null), 2.4).value());
    }

    @Test
    void invertOnlyBooleans() {
        assertEquals(false, apply(t(null, null, null, true, null), true).value());
        assertEquals(true, apply(t(null, null, null, true, null), false).value());
        assertThrows(TransformException.class, () -> apply(t(null, null, null, true, null), 1));
        assertThrows(ValidationException.class,
            () -> Transformations.validate(t(null, null, null, true, null), TypeClass.INTEGER));
        assertThrows(ValidationException.class,
            () -> Transformations.validate(t(5.0, null, null, null, null), TypeClass.BOOLEAN));
    }

    @Test
    void limits() {
        Transformations.Outcome high = apply(t(null, null, null, null, new Limits(0.0, 100.0)), 120);
        assertEquals(100.0, high.value());
        assertTrue(high.limited().contains("100"), high.limited());
        Transformations.Outcome low = apply(t(null, null, null, null, new Limits(0.0, null)), -3);
        assertEquals(0.0, low.value());
        Transformations.Outcome inside = apply(t(null, null, null, null, new Limits(0.0, 100.0)), 50);
        assertEquals(50.0, inside.value());
        assertNull(inside.limited());
        assertThrows(TransformException.class, () -> apply(t(null, null, null, null, new Limits(null, 1.0)), true));
    }

    @Test
    void orderOffsetScaleRoundThenLimits() {
        // (x + 1) scaled 0–10 → 0–27648, rounded, limited to 27648.
        Transformation all = t(1.0, VOLTS_TO_S7, true, null, new Limits(0.0, 27648.0));
        assertEquals(13852.0, apply(all, 4.01).value());
        assertEquals(27648.0, apply(all, 10).value());
        assertTrue(apply(all, 10).limited() != null);
        // Expression then limits.
        Transformation expression = new Transformation(null, null, null, null, "x * 10", new Limits(null, 50.0));
        assertEquals(50.0, apply(expression, 7).value());
    }

    @Test
    void invalidDefinitionsAreRefused() {
        assertThrows(ValidationException.class,
            () -> TransformationRules.validateStructure(t(null, new Scale(1, 0, 1, 10), null, null, null)));
        assertThrows(ValidationException.class,
            () -> TransformationRules.validateStructure(t(null, null, null, null, new Limits(10.0, 1.0))));
        assertThrows(ValidationException.class,
            () -> TransformationRules.validateStructure(t(1.0, null, null, true, null)));
        assertThrows(ValidationException.class,
            () -> TransformationRules.validateStructure(new Transformation(1.0, null, null, null, "x", null)));
        assertThrows(ValidationException.class,
            () -> TransformationRules.validateStructure(Transformation.expression("x +")));
    }
}
