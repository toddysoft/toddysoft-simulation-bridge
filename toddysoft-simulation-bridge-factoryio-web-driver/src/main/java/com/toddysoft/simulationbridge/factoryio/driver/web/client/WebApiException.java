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

/** A failed Web API request; the message names the URL and the cause. */
public class WebApiException extends Exception {

    /** What went wrong. */
    public enum Kind {
        /** No answer within {@code request-timeout-ms}. */
        TIMEOUT,
        /** Connection refused, host unreachable, connection reset, connect timeout. */
        UNREACHABLE,
        /** TLS handshake failed (certificate, host name, protocol) or the trust store could not be read. */
        TLS,
        /** The server answered with an HTTP status other than 200. */
        HTTP_STATUS,
        /** The answer was not valid JSON or not of the observed shape. */
        BAD_RESPONSE,
        /** The client was closed or the calling thread interrupted. */
        CLOSED
    }

    private final Kind kind;

    public WebApiException(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }

    public WebApiException(Kind kind, String message, Throwable cause) {
        super(message, cause);
        this.kind = kind;
    }

    public Kind kind() {
        return kind;
    }
}
