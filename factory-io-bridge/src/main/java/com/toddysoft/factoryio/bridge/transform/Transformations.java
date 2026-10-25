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
import com.toddysoft.factoryio.bridge.model.TransformationRules;
import com.toddysoft.factoryio.bridge.model.ValidationException;
import com.toddysoft.factoryio.bridge.values.TypeClass;

import java.math.BigDecimal;
import java.math.BigInteger;

/**
 * Validates and compiles mapping transformations (contracts/transformations.md): source value →
 * expression or offset/scale/round/invert → limits. The result is a {@code Double} or {@code Boolean};
 * the router then converts it to the target's type. Compiled transformations are immutable and
 * thread-safe.
 */
public final class Transformations {

    /** A transformed value; {@code limited} says which limit applied, else {@code null}. */
    public record Outcome(Object value, String limited) {
    }

    /** A compiled transformation. */
    @FunctionalInterface
    public interface Compiled {

        /**
         * Transforms a source value (a Java number or boolean).
         *
         * @throws TransformException naming the step and the value
         */
        Outcome apply(Object sourceValue);
    }

    /** What a transformation yields, for the target type check. */
    public enum Output {
        NUMBER, BOOLEAN, UNKNOWN
    }

    private Transformations() {
    }

    /**
     * Checks a transformation when it is saved: structure, expression syntax and, if the source type is
     * known, the value types.
     *
     * @param source the source's type class, {@code null} or {@code UNKNOWN} if not known yet
     * @return what the transformation yields
     * @throws ValidationException with a message for the user
     */
    public static Output validate(Transformation t, TypeClass source) {
        TransformationRules.validateStructure(t);
        try {
            Evaluator.Kind x = Evaluator.Kind.of(source);
            Evaluator.Kind result;
            if (t.isExpression()) {
                result = Evaluator.type(Parser.parse(t.expression()), x);
            } else if (t.inverts()) {
                if (x == Evaluator.Kind.NUMBER) {
                    throw new TransformException("invert needs a boolean source, this one is a number");
                }
                result = Evaluator.Kind.BOOLEAN;
            } else if (Structured.present(t)) {
                if (x == Evaluator.Kind.BOOLEAN) {
                    throw new TransformException("offset, scale and round need a number source, this one is a boolean");
                }
                result = Evaluator.Kind.NUMBER;
            } else {
                result = x;
            }
            if (t.limits() != null) {
                if (result == Evaluator.Kind.BOOLEAN) {
                    throw new TransformException("limits need a number, the transformation yields a boolean");
                }
                result = Evaluator.Kind.NUMBER;
            }
            return switch (result) {
                case NUMBER -> Output.NUMBER;
                case BOOLEAN -> Output.BOOLEAN;
                case ANY -> Output.UNKNOWN;
            };
        } catch (TransformException e) {
            throw ValidationException.invalid((t.isExpression() ? "expression: " : "transformation: ") + e.getMessage());
        }
    }

    /** Compiles a validated transformation. */
    public static Compiled compile(Transformation t) {
        Node expression = t.isExpression() ? Parser.parse(t.expression()) : null;
        Transformation.Limits limits = t.limits();
        return sourceValue -> {
            Object x = input(sourceValue);
            Object value;
            try {
                value = expression != null ? Evaluator.evaluate(expression, x) : Structured.apply(t, x);
                Limits.Result limited = Limits.apply(limits, value);
                return new Outcome(limited.value(), limited.limited());
            } catch (TransformException e) {
                throw new TransformException(e.getMessage() + " (x = " + show(x) + ")");
            }
        };
    }

    /** Numbers become {@code Double}, booleans stay. */
    private static Object input(Object value) {
        if (value instanceof Boolean) {
            return value;
        }
        if (value instanceof Double || value instanceof Float || value instanceof Long || value instanceof Integer
            || value instanceof Short || value instanceof Byte || value instanceof BigInteger || value instanceof BigDecimal) {
            double d = ((Number) value).doubleValue();
            if (Double.isNaN(d)) {
                throw new TransformException("the source value is not a number (x = NaN)");
            }
            return d;
        }
        throw new TransformException("a " + (value instanceof String ? "text" : "value like " + value)
            + " cannot be transformed (transformations work on numbers and booleans)");
    }

    private static String show(Object x) {
        return x instanceof Double d ? Limits.plain(d) : String.valueOf(x);
    }
}
