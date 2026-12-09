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

package com.toddysoft.simulationbridge.web;

/**
 * An API answer: a status and a body serialized as JSON ({@code null} for no content), or raw bytes with a
 * content type (downloads).
 */
public record Response(int status, Object body, byte[] raw, String contentType, String fileName) {

    public static Response ok(Object body) {
        return new Response(200, body, null, null, null);
    }

    public static Response created(Object body) {
        return new Response(201, body, null, null, null);
    }

    public static Response noContent() {
        return new Response(204, null, null, null, null);
    }

    public static Response download(byte[] bytes, String contentType, String fileName) {
        return new Response(200, null, bytes, contentType, fileName);
    }
}
