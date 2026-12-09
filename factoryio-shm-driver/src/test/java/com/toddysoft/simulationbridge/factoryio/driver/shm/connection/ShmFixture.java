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

package com.toddysoft.simulationbridge.factoryio.driver.shm.connection;

import com.toddysoft.simulationbridge.factoryio.engineio.DataType;
import com.toddysoft.simulationbridge.factoryio.engineio.MemoryGroup;
import com.toddysoft.simulationbridge.factoryio.engineio.shm.HeapSharedMemory;
import com.toddysoft.simulationbridge.factoryio.engineio.shm.LockResult;
import com.toddysoft.simulationbridge.factoryio.engineio.shm.RawMemoryAccess;
import com.toddysoft.simulationbridge.factoryio.engineio.shm.SharedMemory;
import com.toddysoft.simulationbridge.factoryio.driver.shm.config.FactoryIoShmConfiguration;
import com.toddysoft.simulationbridge.factoryio.driver.web.fake.FakeFactoryIo;
import com.toddysoft.simulationbridge.factoryio.driver.web.tag.Direction;
import com.toddysoft.simulationbridge.factoryio.driver.web.tag.TagType;
import org.apache.plc4x.java.api.PlcConnection;
import org.apache.plc4x.java.spi.config.ConfigurationFactory;
import org.apache.plc4x.java.utils.auditlog.api.AuditLog;

import java.lang.foreign.MemorySegment;
import java.time.Duration;

/**
 * A simulated Engine I/O shared memory seeded with the Filling Tank tags (the same names, types,
 * addresses and values as the Web API fixture), standing in for Factory I/O. Connections opened
 * with {@link #open(String)} use it through the driver's package-private constructor, so production
 * code has no test hook. Part of the shm driver's test-jar (the probe's tests use it).
 */
public final class ShmFixture implements AutoCloseable {

    private final HeapSharedMemory memory = new HeapSharedMemory();
    private final RawMemoryAccess raw = new RawMemoryAccess(memory);

    private ShmFixture() {
    }

    /** The Filling Tank scene, as Factory I/O writes it. */
    public static ShmFixture fillingTank() {
        ShmFixture fixture = new ShmFixture();
        for (FakeFactoryIo.FixtureTag entry : FakeFactoryIo.fixture()) {
            FakeFactoryIo.FakeTag tag = entry.tag();
            Direction direction = Direction.fromWebApiKind(tag.kind()).orElseThrow();
            TagType type = TagType.fromWebApiType(tag.type()).orElseThrow();
            fixture.name(direction, type, tag.address(), tag.name());
            fixture.set(direction, type, tag.address(), entry.value());
        }
        return fixture;
    }

    /** A shared memory without any names (Factory I/O not running, or no scene). */
    public static ShmFixture empty() {
        return new ShmFixture();
    }

    public HeapSharedMemory memory() {
        return memory;
    }

    public RawMemoryAccess raw() {
        return raw;
    }

    /** Opens and connects a {@code factory-io-shm} connection on this memory. */
    public PlcConnection open(String params) throws Exception {
        FactoryIoShmConfiguration configuration = new ConfigurationFactory()
            .createConfiguration(FactoryIoShmConfiguration.class, params);
        FactoryIoShmConnection connection = new FactoryIoShmConnection(configuration, new NotClosing(memory),
            AuditLog.builder().withSource("factory-io-shm").build());
        connection.connect();
        return connection;
    }

    public PlcConnection open() throws Exception {
        return open("");
    }

    /** Writes a tag name as Factory I/O does when it loads a scene. */
    public void name(Direction direction, TagType type, int address, String name) {
        raw.writeName(group(direction), dataType(type), address, name);
    }

    /** Writes a value as Factory I/O does (any direction). */
    public void set(Direction direction, TagType type, int address, Object value) {
        MemoryGroup group = group(direction);
        switch (type) {
            case BIT -> raw.writeBit(group, address, (Boolean) value);
            case INT -> raw.writeInt(group, address, ((Number) value).intValue());
            case FLOAT -> raw.writeFloat(group, address, ((Number) value).floatValue());
        }
    }

    /** The value as Factory I/O would read it. */
    public Object get(Direction direction, TagType type, int address) {
        MemoryGroup group = group(direction);
        return switch (type) {
            case BIT -> raw.readBit(group, address);
            case INT -> raw.readInt(group, address);
            case FLOAT -> raw.readFloat(group, address);
        };
    }

    /** Makes the next lock attempt time out or report an abandoned mutex. */
    public void nextLock(LockResult result) {
        memory.simulateNextLock(result);
    }

    public static MemoryGroup group(Direction direction) {
        return direction == Direction.INPUT ? MemoryGroup.INPUT : MemoryGroup.OUTPUT;
    }

    public static DataType dataType(TagType type) {
        return switch (type) {
            case BIT -> DataType.BIT;
            case INT -> DataType.INT;
            case FLOAT -> DataType.FLOAT;
        };
    }

    @Override
    public void close() {
        memory.close();
    }

    /** Lets several connections share one memory: closing a connection must not close the memory. */
    private record NotClosing(SharedMemory delegate) implements SharedMemory {
        @Override
        public MemorySegment segment() {
            return delegate.segment();
        }

        @Override
        public LockResult lock(Duration timeout) {
            return delegate.lock(timeout);
        }

        @Override
        public void unlock() {
            delegate.unlock();
        }

        @Override
        public void close() {
        }
    }
}
