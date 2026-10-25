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
import com.toddysoft.factoryio.bridge.model.ValidationException;
import com.toddysoft.factoryio.bridge.values.TypeClass;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The expression form of contracts/transformations.md. */
class ExpressionTest {

    private static Object eval(String expression, Object x) {
        return Transformations.compile(Transformation.expression(expression)).apply(x).value();
    }

    private static String saveError(String expression, TypeClass source) {
        return assertThrows(ValidationException.class,
            () -> Transformations.validate(Transformation.expression(expression), source)).getMessage();
    }

    private static String evalError(String expression, Object x) {
        return assertThrows(TransformException.class, () -> eval(expression, x)).getMessage();
    }

    @Test
    void examples() {
        assertEquals(7.0, eval("x * 2 + 1", 3));
        assertEquals(13824.0, eval("round(x * 2764.8)", 5.0));
        assertEquals(true, eval("x > 5.0", 6));
        assertEquals(false, eval("x > 5.0", 5.0f));
        assertEquals(false, eval("not x", true));
        assertEquals(100.0, eval("min(max(x, 0), 100)", 120));
        assertEquals(0.0, eval("min(max(x, 0), 100)", -3));
        assertEquals(42.5, eval("min(max(x, 0), 100)", 42.5));
    }

    @Test
    void precedenceAndAssociativity() {
        assertEquals(7.0, eval("1 + 2 * 3", 0));
        assertEquals(9.0, eval("(1 + 2) * 3", 0));
        assertEquals(-1.0, eval("1 - 1 - 1", 0));
        assertEquals(1.0, eval("8 / 4 / 2", 0));
        assertEquals(-4.0, eval("-x * 2", 2));
        assertEquals(4.0, eval("- -4", 0));
        assertEquals(true, eval("x > 1 and x < 3 or false", 2));
        assertEquals(true, eval("not false and true", 0));
        assertEquals(false, eval("not (true and true)", 0));
        assertEquals(true, eval("x * 2 == 4", 2));
        assertEquals(true, eval("x != 3", 2));
        assertEquals(true, eval("x == true", true));
        assertEquals(1500.0, eval("1.5e3", 0));
        assertEquals(0.025, eval("2.5E-2", 0));
    }

    @Test
    void functions() {
        assertEquals(3.0, eval("abs(x)", -3));
        assertEquals(1.0, eval("round(0.5)", 0));
        assertEquals(-1.0, eval("round(-0.5)", 0));
        assertEquals(2.0, eval("round(2.4999)", 0));
        assertEquals(1.0, eval("min(1, 2)", 0));
        assertEquals(2.0, eval("max(1, 2)", 0));
    }

    @Test
    void syntaxErrorsWhenSavingWithPosition() {
        String error = saveError("x * * 2", null);
        assertTrue(error.contains("position 5"), error);
        assertTrue(saveError("(x + 1", null).contains("')'"), saveError("(x + 1", null));
        assertTrue(saveError("y + 1", null).contains("'y'"));
        assertTrue(saveError("sqrt(x)", null).contains("sqrt"));
        assertTrue(saveError("min(x)", null).contains("min"));
        assertTrue(saveError("x 1", null).contains("position 3"), saveError("x 1", null));
        assertTrue(saveError("x # 1", null).contains("'#'"));
        assertTrue(saveError("x".repeat(1) + " + 1".repeat(130), null).contains("500"));
        assertTrue(saveError("(".repeat(33) + "x" + ")".repeat(33), null).contains("32"));
    }

    @Test
    void typeErrorsWhenSavingIfTheSourceTypeIsKnown() {
        assertTrue(saveError("x + 1", TypeClass.BOOLEAN).contains("number"));
        assertTrue(saveError("not x", TypeClass.FLOAT).contains("boolean"));
        assertTrue(saveError("x and true", TypeClass.INTEGER).contains("boolean"));
        assertTrue(saveError("x == true", TypeClass.INTEGER).contains("compare"));
        assertTrue(saveError("true + 1", null).contains("number"));
        assertTrue(saveError("x", TypeClass.TEXT).contains("text"));
        // Unknown source type: only at evaluation.
        Transformations.validate(Transformation.expression("x + 1"), null);
        Transformations.validate(Transformation.expression("x + 1"), TypeClass.UNKNOWN);
        assertTrue(evalError("x + 1", true).contains("number"));
    }

    @Test
    void evaluationErrors() {
        assertTrue(evalError("x / 0", 1).contains("division by zero"));
        assertTrue(evalError("x * 1e308 * 10", 1).contains("infinite"));
        assertTrue(evalError("x - x", Double.POSITIVE_INFINITY).contains("x"), evalError("x - x", Double.POSITIVE_INFINITY));
        assertTrue(evalError("x", "text").contains("text"));
    }
}
