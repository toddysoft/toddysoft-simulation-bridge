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

import com.toddysoft.factoryio.bridge.engine.Engine;
import com.toddysoft.factoryio.bridge.model.Config;
import com.toddysoft.factoryio.bridge.model.ConfigValidator;
import com.toddysoft.factoryio.bridge.state.BridgeState;
import com.toddysoft.factoryio.bridge.state.StateStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.function.Consumer;
import java.util.function.UnaryOperator;

/**
 * Every configuration change goes through here, one at a time: compute the new configuration, validate
 * it (structure, then the engine's runtime checks), store it, apply it to the engine, log it (FR-025),
 * and only then report success (FR-021).
 */
public final class ConfigService {

    private static final Logger LOGGER = LoggerFactory.getLogger(ConfigService.class);

    private final ConfigStore store;
    private final Engine engine;
    private final StateStore state;

    public ConfigService(ConfigStore store, Engine engine, StateStore state) {
        this.store = store;
        this.engine = engine;
        this.state = state;
    }

    public Config current() {
        return engine.config();
    }

    /**
     * Applies a change.
     *
     * @param change      computes the new configuration from the current one
     * @param check       extra checks of the candidate (e.g. the engine's mapping rules), may be {@code null}
     * @param description what changed, for the log
     */
    public synchronized Config change(UnaryOperator<Config> change, Consumer<Config> check, String description)
        throws ConfigException {
        Config next = change.apply(engine.config());
        ConfigValidator.validate(next);
        if (check != null) {
            check.accept(next);
        }
        store.save(next);
        engine.apply(next);
        LOGGER.info("configuration: {}", description);
        state.configChanged();
        return next;
    }

    /**
     * Replaces the whole configuration (import); a damaged file is kept as a copy, and the bridge works
     * again.
     *
     * @param check extra checks of the candidate, may be {@code null}
     */
    public synchronized Config replace(Config next, Consumer<Config> check, String description) throws ConfigException {
        ConfigValidator.validate(next);
        if (check != null) {
            check.accept(next);
        }
        if (store.isDamaged()) {
            store.replaceDamaged(next);
        } else {
            store.save(next);
        }
        engine.apply(next);
        state.updateBridge(b -> new BridgeState(b.paused(), b.sceneRunning(), null));
        LOGGER.info("configuration: {}", description);
        state.configChanged();
        return next;
    }
}
