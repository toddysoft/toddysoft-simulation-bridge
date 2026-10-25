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

import java.util.List;

/** The syntax tree of an expression. Immutable. */
sealed interface Node {

    /** A number literal. */
    record Num(double value) implements Node {
    }

    /** {@code true} or {@code false}. */
    record Bool(boolean value) implements Node {
    }

    /** The source value {@code x}. */
    record X() implements Node {
    }

    /** {@code -operand} or {@code not operand}. */
    record Unary(String operator, Node operand, int position) implements Node {
    }

    /** Arithmetic, comparison or {@code and}/{@code or}. */
    record Binary(String operator, Node left, Node right, int position) implements Node {
    }

    /** {@code min}, {@code max}, {@code abs}, {@code round}. */
    record Call(String function, List<Node> arguments, int position) implements Node {
    }
}
