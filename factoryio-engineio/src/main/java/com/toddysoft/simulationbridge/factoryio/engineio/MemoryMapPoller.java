// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Consumer;

/**
 * Calls {@link MemoryMap#update()} at a fixed rate on its own dedicated platform (daemon) thread
 * named {@code engineio-poller}. Change listeners therefore run on that thread.
 *
 * <p>Cycles are scheduled at fixed-rate deadlines. If an update takes longer than the interval, the
 * next one starts immediately and the overrun is counted; missed cycles are not caught up.
 * Exceptions from {@code update()} go to the error handler and polling continues. Polling stops by
 * itself when the map is closed.
 *
 * <p><b>Timer resolution:</b> sleeping between cycles uses {@link LockSupport#parkNanos}. On Windows
 * the default timer granularity is about 15.6 ms, so intervals shorter than that are effectively
 * rounded up unless the process raises the system timer resolution.
 */
public final class MemoryMapPoller implements AutoCloseable {

    private final MemoryMap map;
    private final long intervalNanos;
    private final Consumer<Throwable> errorHandler;
    private final Thread thread;
    private volatile boolean running = true;
    private volatile long cycles;
    private volatile long overruns;
    private volatile long errors;

    private MemoryMapPoller(MemoryMap map, Duration interval, Consumer<Throwable> errorHandler) {
        this.map = Objects.requireNonNull(map, "map");
        Objects.requireNonNull(interval, "interval");
        if (interval.isNegative() || interval.isZero()) {
            throw new IllegalArgumentException("interval must be positive: " + interval);
        }
        this.intervalNanos = interval.toNanos();
        this.errorHandler = Objects.requireNonNull(errorHandler, "errorHandler");
        this.thread = Thread.ofPlatform().name("engineio-poller").daemon(true).unstarted(this::loop);
    }

    /** Starts polling {@code map} every {@code interval}. */
    public static MemoryMapPoller start(MemoryMap map, Duration interval, Consumer<Throwable> errorHandler) {
        MemoryMapPoller poller = new MemoryMapPoller(map, interval, errorHandler);
        poller.thread.start();
        return poller;
    }

    private void loop() {
        long next = System.nanoTime();
        while (running) {
            if (!map.isOpen()) {
                break;
            }
            try {
                map.update();
                cycles = cycles + 1;
            } catch (Throwable t) {
                if (!map.isOpen()) {
                    break;
                }
                errors = errors + 1;
                try {
                    errorHandler.accept(t);
                } catch (Throwable ignored) {
                    // a failing error handler must not stop polling
                }
            }
            next += intervalNanos;
            long now = System.nanoTime();
            if (now - next >= 0) {
                overruns = overruns + 1;
                next = now;
                continue;
            }
            long remaining;
            while (running && (remaining = next - System.nanoTime()) > 0) {
                LockSupport.parkNanos(this, remaining);
            }
        }
        running = false;
    }

    /** Asks the poller to stop after the current cycle. */
    public void stop() {
        running = false;
        LockSupport.unpark(thread);
    }

    /** Stops the poller and waits for its thread to end. Idempotent. */
    @Override
    public void close() {
        stop();
        if (Thread.currentThread() != thread) {
            boolean interrupted = false;
            while (thread.isAlive()) {
                try {
                    thread.join();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    public boolean isRunning() {
        return running && thread.isAlive();
    }

    /** Number of successful updates. */
    public long cycles() {
        return cycles;
    }

    /** Number of cycles that started late because the previous one exceeded the interval. */
    public long overruns() {
        return overruns;
    }

    /** Number of failed updates. */
    public long errors() {
        return errors;
    }
}
