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

package com.toddysoft.factoryio.bridge.state;

/**
 * Bridge-wide state.
 *
 * @param paused       whether propagation is paused
 * @param sceneRunning the scene's run state tag, or {@code null} if unknown
 * @param configError  why {@code config.json} could not be read (bridging is stopped), or {@code null}
 */
public record BridgeState(boolean paused, Boolean sceneRunning, String configError) {

    public BridgeState withPaused(boolean value) {
        return new BridgeState(value, sceneRunning, configError);
    }

    public BridgeState withSceneRunning(Boolean value) {
        return new BridgeState(paused, value, configError);
    }
}
