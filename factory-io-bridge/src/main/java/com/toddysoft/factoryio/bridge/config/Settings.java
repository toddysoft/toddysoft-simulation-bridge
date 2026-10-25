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

package com.toddysoft.factoryio.bridge.config;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Server and access settings ({@code settings.json}, never exported; contracts/config-format.md).
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record Settings(Http http, Remote remote, Tls tls, Auth auth) {

    /** @param port default 8085; @param bind default {@code 127.0.0.1} */
    public record Http(Integer port, String bind) {
        public Http {
            port = port == null ? 8085 : port;
            bind = bind == null ? "127.0.0.1" : bind;
        }
    }

    /** Access from other machines: off by default; {@code allowHttp} is the explicit, warned downgrade. */
    public record Remote(Boolean enabled, Boolean allowHttp) {
        public Remote {
            enabled = enabled != null && enabled;
            allowHttp = allowHttp != null && allowHttp;
        }

        @JsonIgnore
        public boolean isEnabled() {
            return enabled;
        }

        @JsonIgnore
        public boolean isAllowHttp() {
            return allowHttp;
        }
    }

    /** Key store for HTTPS when remote access is enabled. */
    public record Tls(String keyStore, String keyStorePassword, String keyStoreType) {
        public Tls {
            keyStoreType = keyStoreType == null ? "PKCS12" : keyStoreType;
        }

        @Override
        public String toString() {
            return "Tls[keyStore=" + keyStore + ", keyStorePassword=" + (keyStorePassword == null ? "null" : "***")
                + ", keyStoreType=" + keyStoreType + "]";
        }
    }

    /** The one account's password hash ({@code pbkdf2-sha256$...}) and the session timeout. */
    public record Auth(String passwordHash, Integer sessionTimeoutMinutes) {
        public Auth {
            sessionTimeoutMinutes = sessionTimeoutMinutes == null ? 480 : sessionTimeoutMinutes;
        }

        @Override
        public String toString() {
            return "Auth[passwordHash=" + (passwordHash == null ? "null" : "***") + ", sessionTimeoutMinutes="
                + sessionTimeoutMinutes + "]";
        }
    }

    public Settings {
        http = http == null ? new Http(null, null) : http;
        remote = remote == null ? new Remote(null, null) : remote;
        tls = tls == null ? new Tls(null, null, null) : tls;
        auth = auth == null ? new Auth(null, null) : auth;
    }

    public static Settings defaults() {
        return new Settings(null, null, null, null);
    }

    public Settings withPort(int port) {
        return new Settings(new Http(port, http.bind()), remote, tls, auth);
    }

    public Settings withPasswordHash(String hash) {
        return new Settings(http, remote, tls, new Auth(hash, auth.sessionTimeoutMinutes()));
    }
}
