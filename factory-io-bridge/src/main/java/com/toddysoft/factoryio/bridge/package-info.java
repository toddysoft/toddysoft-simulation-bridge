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

/**
 * The multi-PLC bridge: drives one Factory I/O scene from several PLCs through the PLC4X API.
 *
 * <p>Start with {@link com.toddysoft.factoryio.bridge.Bridge}.
 *
 * <h2>Lifecycle</h2>
 * {@code Bridge.start} reads {@code settings.json} (and refuses unsafe access settings), loads
 * {@code config.json} (a damaged file stops bridging and is reported, never overwritten), starts the
 * engine and then the HTTP server. Every configuration change goes through
 * {@link com.toddysoft.factoryio.bridge.config.ConfigService}: validate, write to disk, apply to the
 * engine, log, then answer. {@code Bridge.close} stops the server, then the connections.
 *
 * <h2>Threads</h2>
 * <ul>
 *   <li>One platform thread per connection ({@code engine.ConnectionWorker}) makes every PLC4X call of
 *       that connection: connect, browse, read, subscribe, write. Other threads only hand it work.</li>
 *   <li>Drivers deliver subscription events on their own threads; the worker passes them to the
 *       {@code engine.Router}, which is thread-safe and queues writes at the target's worker.</li>
 *   <li>HTTP requests run on virtual threads; each open event stream has one virtual thread.</li>
 *   <li>Shared state is immutable values in {@link com.toddysoft.factoryio.bridge.state.StateStore}
 *       (snapshots for readers, events for listeners); configurations are immutable records.</li>
 * </ul>
 *
 * <h2>Errors</h2>
 * Nothing fails silently (constitution III). A connection that fails shows {@code failing} with the
 * driver's message (secrets masked) and reconnects with back-off (1 s doubling to 10 s); its mappings
 * show {@code failing} too, other connections are not affected. A mapping whose source cannot be read,
 * whose target refuses the write, or whose value cannot be transformed or converted writes nothing and
 * shows {@code failing} with the cause and the value; limits that clamp show {@code limited}. Each
 * transition into {@code failing} is logged once as a warning, values are never logged. The API answers
 * 400 (invalid), 409 (conflict), 401/429 (login), 421/403 (security rules) and 500 (cannot store) with a
 * JSON body {@code {"error", "message"}}.
 */
package com.toddysoft.factoryio.bridge;
