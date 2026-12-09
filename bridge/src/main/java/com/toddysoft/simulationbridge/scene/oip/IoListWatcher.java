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

package com.toddysoft.simulationbridge.scene.oip;

import com.toddysoft.simulationbridge.model.IoList;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Notices when the last imported I/O list changes on disk, so the UI can offer a re-import. It never
 * imports anything itself. Checks every {@value #INTERVAL_SECONDS} seconds; thread-safe.
 */
public final class IoListWatcher implements AutoCloseable {

    static final int INTERVAL_SECONDS = 2;

    private final Supplier<IoList> current;
    private final Consumer<Boolean> onChange;
    private final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(r ->
        Thread.ofPlatform().daemon().name("io-list-watcher").unstarted(r));
    private volatile boolean changedOnDisk;

    /**
     * @param current  the configuration's current I/O list, or {@code null}
     * @param onChange called with the new state when it flips
     */
    public IoListWatcher(Supplier<IoList> current, Consumer<Boolean> onChange) {
        this.current = current;
        this.onChange = onChange;
        executor.scheduleWithFixedDelay(this::check, INTERVAL_SECONDS, INTERVAL_SECONDS, TimeUnit.SECONDS);
    }

    /** Whether the file at the I/O list's path differs from what was imported. */
    public boolean changedOnDisk() {
        return changedOnDisk;
    }

    /** Checks now (the watcher also does it periodically). */
    public void check() {
        boolean changed = false;
        IoList list = current.get();
        if (list != null && list.path() != null && Path.of(list.path()).isAbsolute()) {
            try {
                Path file = Path.of(list.path());
                changed = Files.isRegularFile(file) && !IoListParser.hash(Files.readAllBytes(file)).equals(list.fileHash());
            } catch (IOException | RuntimeException e) {
                changed = false;
            }
        }
        if (changed != changedOnDisk) {
            changedOnDisk = changed;
            onChange.accept(changed);
        }
    }

    @Override
    public void close() {
        executor.shutdownNow();
    }
}
