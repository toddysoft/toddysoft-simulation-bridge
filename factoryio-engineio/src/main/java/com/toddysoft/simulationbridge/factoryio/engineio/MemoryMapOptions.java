// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio;

import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

/** Immutable settings for a {@link MemoryMap}; create with {@link #builder()}. */
public final class MemoryMapOptions {

    /** Name of the Engine I/O file mapping. */
    public static final String DEFAULT_MAPPING_NAME = "EngineIO.MemoryMappedFile.ID";
    /** Name of the Engine I/O mutex. */
    public static final String DEFAULT_MUTEX_NAME = "EngineIO.Mutex.ID";
    /** Same timeout as the original SDK. */
    public static final Duration DEFAULT_LOCK_TIMEOUT = Duration.ofMillis(1000);

    private static final System.Logger LOG = System.getLogger(MemoryMap.class.getName());
    private static final Consumer<Throwable> DEFAULT_ERROR_HANDLER =
            t -> LOG.log(System.Logger.Level.WARNING, "MemoryMap listener failed", t);

    private final Set<BlockId> syncedBlocks;
    private final Duration lockTimeout;
    private final Consumer<Throwable> errorHandler;
    private final Runnable abandonedHandler;
    private final String mappingName;
    private final String mutexName;

    private MemoryMapOptions(Builder b) {
        this.syncedBlocks = b.syncedBlocks;
        this.lockTimeout = b.lockTimeout;
        this.errorHandler = b.errorHandler;
        this.abandonedHandler = b.abandonedHandler;
        this.mappingName = b.mappingName;
        this.mutexName = b.mutexName;
    }

    public static Builder builder() {
        return new Builder();
    }

    /** Default options: all blocks, 1000 ms timeout, Engine I/O object names. */
    public static MemoryMapOptions defaults() {
        return builder().build();
    }

    /** The blocks synchronized by {@link MemoryMap#update()}, in shared-memory order. */
    public Set<BlockId> syncedBlocks() {
        return syncedBlocks;
    }

    public Duration lockTimeout() {
        return lockTimeout;
    }

    /** Receives exceptions thrown by change listeners. */
    public Consumer<Throwable> errorHandler() {
        return errorHandler;
    }

    /** Called (after the update) when the mutex was abandoned by a crashed holder; may be {@code null}. */
    public Runnable abandonedHandler() {
        return abandonedHandler;
    }

    public String mappingName() {
        return mappingName;
    }

    public String mutexName() {
        return mutexName;
    }

    public static final class Builder {
        private Set<BlockId> syncedBlocks = BlockId.all();
        private Duration lockTimeout = DEFAULT_LOCK_TIMEOUT;
        private Consumer<Throwable> errorHandler = DEFAULT_ERROR_HANDLER;
        private Runnable abandonedHandler;
        private String mappingName = DEFAULT_MAPPING_NAME;
        private String mutexName = DEFAULT_MUTEX_NAME;

        private Builder() {
        }

        /** Blocks to synchronize (default: all 30). Points of other blocks are not accessible. */
        public Builder syncedBlocks(Set<BlockId> blocks) {
            Objects.requireNonNull(blocks, "blocks");
            if (blocks.isEmpty()) {
                throw new IllegalArgumentException("at least one block must be synced");
            }
            Set<BlockId> ordered = new LinkedHashSet<>();
            for (BlockId id : BlockId.all()) {
                if (blocks.contains(id)) {
                    ordered.add(id);
                }
            }
            this.syncedBlocks = Collections.unmodifiableSet(ordered);
            return this;
        }

        /** How long {@link MemoryMap#update()} waits for the shared mutex (default 1000 ms). */
        public Builder lockTimeout(Duration timeout) {
            Objects.requireNonNull(timeout, "timeout");
            if (timeout.isNegative() || timeout.isZero()) {
                throw new IllegalArgumentException("lock timeout must be positive: " + timeout);
            }
            this.lockTimeout = timeout;
            return this;
        }

        public Builder errorHandler(Consumer<Throwable> handler) {
            this.errorHandler = Objects.requireNonNull(handler, "handler");
            return this;
        }

        public Builder abandonedHandler(Runnable handler) {
            this.abandonedHandler = handler;
            return this;
        }

        /** Windows file mapping name; only for tests or special setups. */
        public Builder mappingName(String name) {
            this.mappingName = Objects.requireNonNull(name, "name");
            return this;
        }

        /** Windows mutex name; only for tests or special setups. */
        public Builder mutexName(String name) {
            this.mutexName = Objects.requireNonNull(name, "name");
            return this;
        }

        public MemoryMapOptions build() {
            return new MemoryMapOptions(this);
        }
    }
}
