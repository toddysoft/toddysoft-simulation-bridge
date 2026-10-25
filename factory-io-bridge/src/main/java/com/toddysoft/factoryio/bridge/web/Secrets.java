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

package com.toddysoft.factoryio.bridge.web;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Masks the secret parts of connection strings for the UI and logs (FR-004): query parameters whose name
 * contains {@code password}, {@code passwd}, {@code pwd}, {@code secret}, {@code token} or {@code key}, and
 * the password in {@code user:password@} user information.
 */
public final class Secrets {

    public static final String MASK = "***";
    private static final Pattern SECRET_NAME = Pattern.compile("(?i).*(password|passwd|pwd|secret|token|key).*");
    private static final Pattern USER_INFO = Pattern.compile("^([a-z0-9+.:-]*://[^/@?:]*):([^@/?]*)@");

    private Secrets() {
    }

    public static String mask(String connectionString) {
        if (connectionString == null) {
            return null;
        }
        String result = USER_INFO.matcher(connectionString).replaceFirst("$1:" + MASK + "@");
        int q = result.indexOf('?');
        if (q < 0) {
            return result;
        }
        StringBuilder sb = new StringBuilder(result.substring(0, q + 1));
        String[] pairs = result.substring(q + 1).split("&", -1);
        for (int i = 0; i < pairs.length; i++) {
            String[] kv = pairs[i].split("=", 2);
            if (i > 0) {
                sb.append('&');
            }
            sb.append(kv[0]);
            if (kv.length > 1) {
                sb.append('=').append(SECRET_NAME.matcher(kv[0]).matches() ? MASK : kv[1]);
            }
        }
        return sb.toString();
    }

    /** Puts the stored secrets back where the edited connection string still has the mask. */
    public static String unmask(String edited, String stored) {
        if (edited == null || stored == null || !edited.contains(MASK)) {
            return edited;
        }
        String result = edited;
        Matcher storedUser = USER_INFO.matcher(stored);
        Matcher editedUser = USER_INFO.matcher(result);
        if (storedUser.find() && editedUser.find() && editedUser.group(2).equals(MASK)) {
            result = editedUser.replaceFirst(Matcher.quoteReplacement(editedUser.group(1) + ":" + storedUser.group(2) + "@"));
        }
        Map<String, String> storedParams = params(stored);
        int q = result.indexOf('?');
        if (q < 0) {
            return result;
        }
        StringBuilder sb = new StringBuilder(result.substring(0, q + 1));
        String[] pairs = result.substring(q + 1).split("&", -1);
        for (int i = 0; i < pairs.length; i++) {
            String[] kv = pairs[i].split("=", 2);
            if (i > 0) {
                sb.append('&');
            }
            sb.append(kv[0]);
            if (kv.length > 1) {
                String value = kv[1].equals(MASK) && storedParams.containsKey(kv[0]) ? storedParams.get(kv[0]) : kv[1];
                sb.append('=').append(value);
            }
        }
        return sb.toString();
    }

    /**
     * Removes a connection string's secrets from a text, e.g. a driver's error message that quotes the
     * connection string: the string itself is replaced by its masked form, any remaining secret value by
     * the mask.
     */
    public static String scrub(String text, String connectionString) {
        if (text == null || connectionString == null) {
            return text;
        }
        String result = text.replace(connectionString, mask(connectionString));
        Matcher user = USER_INFO.matcher(connectionString);
        if (user.find() && !user.group(2).isEmpty()) {
            result = result.replace(user.group(2), MASK);
        }
        for (Map.Entry<String, String> param : params(connectionString).entrySet()) {
            if (SECRET_NAME.matcher(param.getKey()).matches() && !param.getValue().isEmpty()) {
                result = result.replace(param.getValue(), MASK);
            }
        }
        return result;
    }

    private static Map<String, String> params(String connectionString) {
        Map<String, String> map = new LinkedHashMap<>();
        int q = connectionString.indexOf('?');
        if (q >= 0) {
            for (String pair : connectionString.substring(q + 1).split("&")) {
                String[] kv = pair.split("=", 2);
                if (kv.length > 1) {
                    map.put(kv[0], kv[1]);
                }
            }
        }
        return map;
    }
}
