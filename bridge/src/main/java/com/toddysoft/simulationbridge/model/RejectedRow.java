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

package com.toddysoft.simulationbridge.model;

/**
 * A row of an I/O list that was not imported.
 *
 * @param line   its line in the file
 * @param text   the row as written, shortened to {@value #MAX_TEXT} characters
 * @param reason why it was not imported
 */
public record RejectedRow(int line, String text, String reason) {

    public static final int MAX_TEXT = 200;

    public RejectedRow {
        if (text != null && text.length() > MAX_TEXT) {
            text = text.substring(0, MAX_TEXT - 1) + "…";
        }
    }
}
