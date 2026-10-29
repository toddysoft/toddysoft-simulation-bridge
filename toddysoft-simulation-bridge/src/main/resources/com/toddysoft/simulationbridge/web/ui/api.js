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

// HTTP API and event stream of the bridge.

export class ApiFailure extends Error {
    constructor(status, body) {
        super(body && body.message ? body.message : `HTTP ${status}`);
        this.status = status;
        this.body = body || {};
    }
}

/** Calls the API; resolves with the JSON body (or null), rejects with ApiFailure. */
export async function api(method, path, body) {
    const options = {method, headers: {'Accept': 'application/json'}, credentials: 'same-origin'};
    if (method !== 'GET') {
        options.headers['X-Bridge-Request'] = '1';
    }
    if (body !== undefined) {
        options.headers['Content-Type'] = 'application/json';
        options.body = typeof body === 'string' ? body : JSON.stringify(body);
    }
    const response = await fetch(path, options);
    if (response.status === 401) {
        window.location.href = '/login';
        throw new ApiFailure(401, {message: 'login required'});
    }
    const text = await response.text();
    const data = text ? JSON.parse(text) : null;
    if (!response.ok) {
        throw new ApiFailure(response.status, data);
    }
    return data;
}

/** Opens the event stream; calls handler(type, data) for every event. Reconnects by itself. */
export function events(handler) {
    const source = new EventSource('/api/events', {withCredentials: true});
    for (const type of ['snapshot', 'connection', 'tags', 'values', 'tagValues', 'bridge', 'config', 'scene',
        'measurement', 'ioList', 'health']) {
        source.addEventListener(type, event => handler(type, JSON.parse(event.data)));
    }
    source.onerror = () => handler('disconnected', null);
    return source;
}
