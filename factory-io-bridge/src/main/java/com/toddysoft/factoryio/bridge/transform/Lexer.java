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

import java.util.ArrayList;
import java.util.List;

/** Splits an expression into tokens (contracts/transformations.md). Positions are 1-based characters. */
final class Lexer {

    enum Kind {
        NUMBER, NAME, OPERATOR, OPEN, CLOSE, COMMA, END
    }

    record Token(Kind kind, String text, int position) {

        boolean is(Kind k, String t) {
            return kind == k && text.equals(t);
        }

        String describe() {
            return kind == Kind.END ? "the end" : "'" + text + "'";
        }
    }

    private Lexer() {
    }

    static List<Token> tokens(String text) {
        List<Token> result = new ArrayList<>();
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            int position = i + 1;
            if (Character.isWhitespace(c)) {
                i++;
            } else if (Character.isDigit(c) || (c == '.' && i + 1 < text.length() && Character.isDigit(text.charAt(i + 1)))) {
                int end = number(text, i);
                result.add(new Token(Kind.NUMBER, text.substring(i, end), position));
                i = end;
            } else if (Character.isLetter(c) || c == '_') {
                int end = i;
                while (end < text.length() && (Character.isLetterOrDigit(text.charAt(end)) || text.charAt(end) == '_')) {
                    end++;
                }
                result.add(new Token(Kind.NAME, text.substring(i, end), position));
                i = end;
            } else if (c == '(') {
                result.add(new Token(Kind.OPEN, "(", position));
                i++;
            } else if (c == ')') {
                result.add(new Token(Kind.CLOSE, ")", position));
                i++;
            } else if (c == ',') {
                result.add(new Token(Kind.COMMA, ",", position));
                i++;
            } else if ("<>=!".indexOf(c) >= 0) {
                boolean twoChars = i + 1 < text.length() && text.charAt(i + 1) == '=';
                String op = twoChars ? text.substring(i, i + 2) : String.valueOf(c);
                if (op.equals("=") || op.equals("!")) {
                    throw new TransformException("unexpected '" + op + "' at position " + position
                        + (op.equals("=") ? " (compare with '==')" : " (use 'not' or '!=')"));
                }
                result.add(new Token(Kind.OPERATOR, op, position));
                i += op.length();
            } else if ("+-*/".indexOf(c) >= 0) {
                result.add(new Token(Kind.OPERATOR, String.valueOf(c), position));
                i++;
            } else {
                throw new TransformException("unexpected '" + c + "' at position " + position);
            }
        }
        result.add(new Token(Kind.END, "", text.length() + 1));
        return result;
    }

    /** digits [ "." digits ] [ ( "e" | "E" ) [ "+" | "-" ] digits ] */
    private static int number(String text, int start) {
        int i = digits(text, start);
        if (i < text.length() && text.charAt(i) == '.') {
            int after = digits(text, i + 1);
            if (after == i + 1) {
                throw new TransformException("a digit must follow '.' at position " + (i + 2));
            }
            i = after;
        }
        if (i < text.length() && (text.charAt(i) == 'e' || text.charAt(i) == 'E')) {
            int j = i + 1;
            if (j < text.length() && (text.charAt(j) == '+' || text.charAt(j) == '-')) {
                j++;
            }
            int after = digits(text, j);
            if (after == j) {
                throw new TransformException("the exponent needs digits at position " + (j + 1));
            }
            i = after;
        }
        return i;
    }

    private static int digits(String text, int start) {
        int i = start;
        while (i < text.length() && Character.isDigit(text.charAt(i))) {
            i++;
        }
        return i;
    }
}
