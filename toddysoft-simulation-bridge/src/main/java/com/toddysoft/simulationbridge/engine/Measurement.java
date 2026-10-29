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

import java.util.ArrayList;
import java.util.List;

/**
 * The latency measurement of one round trip: a sensor of the scene mapped to a PLC, and the PLC's output
 * mapped back to an actuator. For each change it records when the sensor change arrived from the scene
 * (t1), when it was written to the PLC (t2), when the PLC's output change arrived (t3) and when that was
 * written to the scene (t4). Off by default; when off, the hooks cost one volatile read.
 *
 * <p>Thread-safe: the hooks are called from the connection workers' and the drivers' threads; a running
 * measurement serialises them on itself.
 */
public final class Measurement {

    /** At most this many samples are kept; older ones are dropped. */
    public static final int MAX_SAMPLES = 10_000;

    /** Statistics of one leg of the round trip, in milliseconds. */
    public record Leg(String name, int count, double medianMs, double p95Ms, double worstMs) {
    }

    /** What the measurement has found so far. */
    public record Summary(boolean running, String sensorMappingId, String actuatorMappingId, int samples,
                          List<Leg> legs) {
    }

    private volatile Run run;
    private volatile Summary last = new Summary(false, null, null, 0, List.of());

    /** Starts measuring the round trip of the two mappings; a running measurement is replaced. */
    public void start(String sensorMappingId, String actuatorMappingId) {
        run = new Run(sensorMappingId, actuatorMappingId);
    }

    /** Stops measuring and returns the result; it stays available from {@link #summary()}. */
    public Summary stop() {
        Run current = run;
        run = null;
        if (current != null) {
            last = current.summary(false);
        }
        return last;
    }

    public boolean running() {
        return run != null;
    }

    public Summary summary() {
        Run current = run;
        return current == null ? last : current.summary(true);
    }

    /** The complete samples of the running (or last) measurement: {t1, t2, t3, t4} in nanoseconds. */
    List<long[]> samples() {
        Run current = run;
        return current == null ? List.of() : current.samples();
    }

    /** A changed source value of the mapping arrived (it is about to be propagated). */
    void sourceChanged(String mappingId, long nanos) {
        Run current = run;
        if (current != null) {
            current.sourceChanged(mappingId, nanos);
        }
    }

    /** The mapping's target was written successfully. */
    void written(String mappingId, long nanos) {
        Run current = run;
        if (current != null) {
            current.written(mappingId, nanos);
        }
    }

    private static final class Run {
        private final String sensor;
        private final String actuator;
        private final long[][] ring = new long[MAX_SAMPLES][];
        private int next;
        private int count;
        /** The round trip in progress: t1..t4, 0 while not reached; {@code null} if none. */
        private long[] open;

        Run(String sensor, String actuator) {
            this.sensor = sensor;
            this.actuator = actuator;
        }

        synchronized void sourceChanged(String mappingId, long nanos) {
            if (mappingId.equals(sensor)) {
                if (open == null || open[2] == 0) {
                    // a new round trip; one still waiting for the PLC is superseded
                    open = new long[] {nanos, 0, 0, 0};
                }
            } else if (mappingId.equals(actuator) && open != null && open[1] != 0 && open[2] == 0) {
                open[2] = nanos;
            }
        }

        synchronized void written(String mappingId, long nanos) {
            if (open == null) {
                return;
            }
            if (mappingId.equals(sensor) && open[1] == 0) {
                open[1] = nanos;
            } else if (mappingId.equals(actuator) && open[2] != 0 && open[3] == 0) {
                open[3] = nanos;
                ring[next] = open;
                next = (next + 1) % MAX_SAMPLES;
                count = Math.min(count + 1, MAX_SAMPLES);
                open = null;
            }
        }

        synchronized List<long[]> samples() {
            List<long[]> list = new ArrayList<>(count);
            int first = count < MAX_SAMPLES ? 0 : next;
            for (int i = 0; i < count; i++) {
                list.add(ring[(first + i) % MAX_SAMPLES].clone());
            }
            return list;
        }

        Summary summary(boolean running) {
            List<long[]> samples = samples();
            List<Leg> legs = List.of(
                leg("scene to PLC", samples, 0, 1),
                leg("PLC reaction", samples, 1, 2),
                leg("PLC to scene", samples, 2, 3),
                leg("total", samples, 0, 3));
            return new Summary(running, sensor, actuator, samples.size(), legs);
        }

        private static Leg leg(String name, List<long[]> samples, int from, int to) {
            long[] durations = samples.stream().mapToLong(s -> s[to] - s[from]).sorted().toArray();
            return new Leg(name, durations.length, ms(percentile(durations, 50)), ms(percentile(durations, 95)),
                ms(durations.length == 0 ? 0 : durations[durations.length - 1]));
        }
    }

    /** The percentile of sorted values (nearest rank), 0 if there are none. */
    static long percentile(long[] sorted, int percent) {
        if (sorted.length == 0) {
            return 0;
        }
        int rank = (int) Math.ceil(percent / 100.0 * sorted.length);
        return sorted[Math.max(0, Math.min(sorted.length - 1, rank - 1))];
    }

    static double ms(long nanos) {
        return Math.round(nanos / 10_000.0) / 100.0;
    }
}
