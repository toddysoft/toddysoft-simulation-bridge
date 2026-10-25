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

/** A configuration change that breaks a rule; the message says which and why. */
public class ValidationException extends RuntimeException {

    /** Kind of problem, for the HTTP status: a broken rule (400) or a conflict with existing data (409). */
    public enum Kind {
        INVALID, CONFLICT
    }

    private final Kind kind;

    public ValidationException(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }

    public static ValidationException invalid(String message) {
        return new ValidationException(Kind.INVALID, message);
    }

    public static ValidationException conflict(String message) {
        return new ValidationException(Kind.CONFLICT, message);
    }

    public Kind kind() {
        return kind;
    }
}
