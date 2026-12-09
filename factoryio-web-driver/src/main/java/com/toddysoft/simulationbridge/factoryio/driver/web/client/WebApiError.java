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

package com.toddysoft.simulationbridge.factoryio.driver.web.client;

/**
 * A per-item error of a batch write, reported with HTTP 200, e.g.
 * {@code {id, code: 406, error: "Not allowed to set value of an input tag."}}.
 */
public record WebApiError(String id, int code, String error) {

    /** The code Factory I/O reports for writing an input. */
    public static final int INPUT_NOT_WRITABLE = 406;
}
