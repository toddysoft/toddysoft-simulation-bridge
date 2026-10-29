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
package com.toddysoft.bridge.factoryio.transform;

import com.toddysoft.bridge.factoryio.values.TypeClass;

/**
 * Type checking and evaluation of an expression. Values are {@code Double} (all numbers) or
 * {@code Boolean}.
 */
final class Evaluator {

    /** What an expression part yields; {@code ANY} when it depends on an unknown source type. */
    enum Kind {
        NUMBER, BOOLEAN, ANY;

        static Kind of(TypeClass type) {
            if (type == null) {
                return ANY;
            }
            return switch (type) {
                case BOOLEAN -> BOOLEAN;
                case INTEGER, FLOAT -> NUMBER;
                case TEXT, OTHER -> throw new TransformException("a " + (type == TypeClass.TEXT ? "text" : "value of this type")
                    + " source cannot be transformed (transformations work on numbers and booleans)");
                case UNKNOWN -> ANY;
            };
        }
    }

    private Evaluator() {
    }

    // ---------------------------------------------------------------------------------------------
    // Types (when saving)
    // ---------------------------------------------------------------------------------------------

    static Kind type(Node node, Kind x) {
        return switch (node) {
            case Node.Num n -> Kind.NUMBER;
            case Node.Bool b -> Kind.BOOLEAN;
            case Node.X v -> x;
            case Node.Unary u -> {
                Kind operand = type(u.operand(), x);
                if (u.operator().equals("not")) {
                    require(operand, Kind.BOOLEAN, "not", u.position());
                    yield Kind.BOOLEAN;
                }
                require(operand, Kind.NUMBER, "-", u.position());
                yield Kind.NUMBER;
            }
            case Node.Binary b -> binaryType(b, type(b.left(), x), type(b.right(), x));
            case Node.Call c -> {
                for (Node argument : c.arguments()) {
                    require(type(argument, x), Kind.NUMBER, c.function(), c.position());
                }
                yield Kind.NUMBER;
            }
        };
    }

    private static Kind binaryType(Node.Binary b, Kind left, Kind right) {
        switch (b.operator()) {
            case "and", "or" -> {
                require(left, Kind.BOOLEAN, b.operator(), b.position());
                require(right, Kind.BOOLEAN, b.operator(), b.position());
                return Kind.BOOLEAN;
            }
            case "==", "!=" -> {
                if (left != Kind.ANY && right != Kind.ANY && left != right) {
                    throw new TransformException("cannot compare a number with a boolean ('" + b.operator()
                        + "' at position " + b.position() + ")");
                }
                return Kind.BOOLEAN;
            }
            case "<", "<=", ">", ">=" -> {
                require(left, Kind.NUMBER, b.operator(), b.position());
                require(right, Kind.NUMBER, b.operator(), b.position());
                return Kind.BOOLEAN;
            }
            default -> {
                require(left, Kind.NUMBER, b.operator(), b.position());
                require(right, Kind.NUMBER, b.operator(), b.position());
                return Kind.NUMBER;
            }
        }
    }

    private static void require(Kind actual, Kind expected, String operator, int position) {
        if (actual != Kind.ANY && actual != expected) {
            throw new TransformException("'" + operator + "' at position " + position + " needs "
                + (expected == Kind.NUMBER ? "numbers" : "booleans") + ", not a " + name(actual));
        }
    }

    private static String name(Kind kind) {
        return kind == Kind.NUMBER ? "number" : "boolean";
    }

    // ---------------------------------------------------------------------------------------------
    // Evaluation
    // ---------------------------------------------------------------------------------------------

    /** Evaluates with {@code x} a {@code Double} or {@code Boolean}. */
    static Object evaluate(Node node, Object x) {
        return switch (node) {
            case Node.Num n -> n.value();
            case Node.Bool b -> b.value();
            case Node.X v -> x;
            case Node.Unary u -> u.operator().equals("not")
                ? !bool(evaluate(u.operand(), x), "not", u.position())
                : finite(-number(evaluate(u.operand(), x), "-", u.position()), "-", u.position());
            case Node.Binary b -> binary(b, x);
            case Node.Call c -> call(c, x);
        };
    }

    private static Object binary(Node.Binary b, Object x) {
        String op = b.operator();
        if (op.equals("and")) {
            return bool(evaluate(b.left(), x), op, b.position()) && bool(evaluate(b.right(), x), op, b.position());
        }
        if (op.equals("or")) {
            return bool(evaluate(b.left(), x), op, b.position()) || bool(evaluate(b.right(), x), op, b.position());
        }
        Object left = evaluate(b.left(), x);
        Object right = evaluate(b.right(), x);
        if (op.equals("==") || op.equals("!=")) {
            if (left.getClass() != right.getClass()) {
                throw new TransformException("cannot compare a number with a boolean ('" + op + "' at position "
                    + b.position() + ")");
            }
            return op.equals("==") == left.equals(right);
        }
        double l = number(left, op, b.position());
        double r = number(right, op, b.position());
        return switch (op) {
            case "<" -> l < r;
            case "<=" -> l <= r;
            case ">" -> l > r;
            case ">=" -> l >= r;
            case "+" -> finite(l + r, op, b.position());
            case "-" -> finite(l - r, op, b.position());
            case "*" -> finite(l * r, op, b.position());
            case "/" -> {
                if (r == 0) {
                    throw new TransformException("division by zero ('/' at position " + b.position() + ")");
                }
                yield finite(l / r, op, b.position());
            }
            default -> throw new IllegalStateException(op);
        };
    }

    private static Object call(Node.Call c, Object x) {
        double first = number(evaluate(c.arguments().get(0), x), c.function(), c.position());
        return switch (c.function()) {
            case "abs" -> Math.abs(first);
            case "round" -> roundHalfAwayFromZero(first);
            case "min" -> Math.min(first, number(evaluate(c.arguments().get(1), x), c.function(), c.position()));
            case "max" -> Math.max(first, number(evaluate(c.arguments().get(1), x), c.function(), c.position()));
            default -> throw new IllegalStateException(c.function());
        };
    }

    static double roundHalfAwayFromZero(double value) {
        return Math.signum(value) * Math.floor(Math.abs(value) + 0.5);
    }

    private static double number(Object value, String operator, int position) {
        if (value instanceof Double d) {
            return d;
        }
        throw new TransformException("'" + operator + "' at position " + position + " needs numbers, not a boolean");
    }

    private static boolean bool(Object value, String operator, int position) {
        if (value instanceof Boolean b) {
            return b;
        }
        throw new TransformException("'" + operator + "' at position " + position + " needs booleans, not a number");
    }

    private static double finite(double value, String operator, int position) {
        if (Double.isNaN(value)) {
            throw new TransformException("the result of '" + operator + "' at position " + position + " is not a number");
        }
        if (Double.isInfinite(value)) {
            throw new TransformException("the result of '" + operator + "' at position " + position + " is infinite");
        }
        return value;
    }
}
