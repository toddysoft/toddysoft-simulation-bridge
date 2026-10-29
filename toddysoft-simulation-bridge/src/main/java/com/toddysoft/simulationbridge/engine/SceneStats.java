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

package com.toddysoft.simulationbridge.engine;

/**
 * How the scene is actually read: the interval between the scene connection's polls, and the interval
 * between polls in which any of the scene's values had changed (how often the simulator refreshes what it
 * serves, e.g. OIP's Modbus server image). Medians over the last {@value #WINDOW} intervals.
 *
 * <p>Thread-safe: written by the scene's worker, read by the API.
 */
public final class SceneStats {

    static final int WINDOW = 512;

    /**
     * @param configuredPollMs  the scene connection's poll interval
     * @param pollIntervalMs    the median actual interval between polls, or {@code null} before two polls
     * @param refreshIntervalMs the median interval between polls with changed values, or {@code null}
     * @param polls             polls counted since the scene connected
     */
    public record Summary(Integer configuredPollMs, Double pollIntervalMs, Double refreshIntervalMs, long polls) {
    }

    private final long[] pollIntervals = new long[WINDOW];
    private final long[] refreshIntervals = new long[WINDOW];
    private int pollCount;
    private int refreshCount;
    private long polls;
    private long lastPoll;
    private long lastChange;

    /** A poll of the scene ended; {@code changed}: some value differed from the previous poll. */
    synchronized void polled(long nanos, boolean changed) {
        if (lastPoll != 0) {
            pollIntervals[(int) (polls % WINDOW)] = nanos - lastPoll;
            pollCount = Math.min(pollCount + 1, WINDOW);
        }
        polls++;
        lastPoll = nanos;
        if (changed) {
            if (lastChange != 0) {
                refreshIntervals[refreshCount % WINDOW] = nanos - lastChange;
                refreshCount++;
            }
            lastChange = nanos;
        }
    }

    /** Starts over (the scene connection was replaced or reconnected). */
    synchronized void reset() {
        pollCount = 0;
        refreshCount = 0;
        polls = 0;
        lastPoll = 0;
        lastChange = 0;
    }

    synchronized Summary summary(Integer configuredPollMs) {
        return new Summary(configuredPollMs, median(pollIntervals, pollCount),
            median(refreshIntervals, Math.min(refreshCount, WINDOW)), polls);
    }

    private static Double median(long[] values, int count) {
        if (count == 0) {
            return null;
        }
        long[] used = java.util.Arrays.copyOf(values, count);
        java.util.Arrays.sort(used);
        return Measurement.ms(Measurement.percentile(used, 50));
    }
}
