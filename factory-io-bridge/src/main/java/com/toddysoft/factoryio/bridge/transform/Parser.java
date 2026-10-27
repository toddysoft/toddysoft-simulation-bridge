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

import com.toddysoft.factoryio.bridge.transform.Lexer.Kind;
import com.toddysoft.factoryio.bridge.transform.Lexer.Token;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Recursive-descent parser for transformation expressions (see the bridge README). */
public final class Parser {

    /** Longest expression accepted. */
    public static final int MAX_LENGTH = 500;
    /** Deepest nesting accepted. */
    public static final int MAX_DEPTH = 32;

    private static final Map<String, Integer> FUNCTIONS = Map.of("min", 2, "max", 2, "abs", 1, "round", 1);
    private static final Set<String> COMPARISONS = Set.of("<", "<=", ">", ">=", "==", "!=");

    private final List<Token> tokens;
    private int next;
    private int depth;

    private Parser(List<Token> tokens) {
        this.tokens = tokens;
    }

    /**
     * Parses an expression.
     *
     * @throws TransformException naming the problem and its position
     */
    static Node parse(String text) {
        if (text.length() > MAX_LENGTH) {
            throw new TransformException("the expression has " + text.length() + " characters, at most " + MAX_LENGTH
                + " are allowed");
        }
        Parser parser = new Parser(Lexer.tokens(text));
        Node node = parser.or();
        Token rest = parser.peek();
        if (rest.kind() != Kind.END) {
            throw new TransformException("unexpected " + rest.describe() + " at position " + rest.position());
        }
        return node;
    }

    /** Checks the syntax only. */
    public static void check(String text) {
        parse(text);
    }

    private Token peek() {
        return tokens.get(next);
    }

    private Token take() {
        return tokens.get(next++);
    }

    private void enter(Token at) {
        if (++depth > MAX_DEPTH) {
            throw new TransformException("the expression is nested more than " + MAX_DEPTH + " levels deep (position "
                + at.position() + ")");
        }
    }

    private Node or() {
        enter(peek());
        Node left = and();
        while (peek().is(Kind.NAME, "or")) {
            Token op = take();
            left = new Node.Binary("or", left, and(), op.position());
        }
        depth--;
        return left;
    }

    private Node and() {
        Node left = not();
        while (peek().is(Kind.NAME, "and")) {
            Token op = take();
            left = new Node.Binary("and", left, not(), op.position());
        }
        return left;
    }

    private Node not() {
        if (peek().is(Kind.NAME, "not")) {
            Token op = take();
            enter(op);
            Node operand = not();
            depth--;
            return new Node.Unary("not", operand, op.position());
        }
        return compare();
    }

    private Node compare() {
        Node left = sum();
        if (peek().kind() == Kind.OPERATOR && COMPARISONS.contains(peek().text())) {
            Token op = take();
            left = new Node.Binary(op.text(), left, sum(), op.position());
        }
        return left;
    }

    private Node sum() {
        Node left = product();
        while (peek().is(Kind.OPERATOR, "+") || peek().is(Kind.OPERATOR, "-")) {
            Token op = take();
            left = new Node.Binary(op.text(), left, product(), op.position());
        }
        return left;
    }

    private Node product() {
        Node left = unary();
        while (peek().is(Kind.OPERATOR, "*") || peek().is(Kind.OPERATOR, "/")) {
            Token op = take();
            left = new Node.Binary(op.text(), left, unary(), op.position());
        }
        return left;
    }

    private Node unary() {
        if (peek().is(Kind.OPERATOR, "-")) {
            Token op = take();
            enter(op);
            Node operand = unary();
            depth--;
            return new Node.Unary("-", operand, op.position());
        }
        return primary();
    }

    private Node primary() {
        Token token = take();
        switch (token.kind()) {
            case NUMBER -> {
                return new Node.Num(Double.parseDouble(token.text()));
            }
            case OPEN -> {
                Node inner = or();
                expect(Kind.CLOSE, "')'");
                return inner;
            }
            case NAME -> {
                return name(token);
            }
            default -> throw new TransformException("expected a number, x, true, false, a function or '(' but found "
                + token.describe() + " at position " + token.position());
        }
    }

    private Node name(Token token) {
        switch (token.text()) {
            case "x" -> {
                return new Node.X();
            }
            case "true" -> {
                return new Node.Bool(true);
            }
            case "false" -> {
                return new Node.Bool(false);
            }
            default -> {
                Integer arity = FUNCTIONS.get(token.text());
                if (arity == null) {
                    throw new TransformException("unknown name '" + token.text() + "' at position " + token.position()
                        + " (known: x, true, false, and, or, not, min, max, abs, round)");
                }
                expect(Kind.OPEN, "'(' after " + token.text());
                List<Node> arguments = new ArrayList<>();
                arguments.add(or());
                while (peek().kind() == Kind.COMMA) {
                    take();
                    arguments.add(or());
                }
                expect(Kind.CLOSE, "')'");
                if (arguments.size() != arity) {
                    throw new TransformException(token.text() + " takes " + arity + " argument" + (arity == 1 ? "" : "s")
                        + ", not " + arguments.size() + " (position " + token.position() + ")");
                }
                return new Node.Call(token.text(), List.copyOf(arguments), token.position());
            }
        }
    }

    private void expect(Kind kind, String what) {
        Token token = take();
        if (token.kind() != kind) {
            throw new TransformException("expected " + what + " but found " + token.describe() + " at position "
                + token.position());
        }
    }
}
