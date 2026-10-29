// Copyright (c) 2026 Christofer Dutz. Licensed under the Microsoft Public License (Ms-PL);
// see LICENSE. Derived from the Factory I/O SDK (Engine I/O), Copyright (C) Real Games.
// Unofficial port; not affiliated with or endorsed by Real Games.
package com.toddysoft.simulationbridge.factoryio.engineio.shm;

import com.toddysoft.simulationbridge.factoryio.engineio.DataType;
import com.toddysoft.simulationbridge.factoryio.engineio.MemoryGroup;
import com.toddysoft.simulationbridge.factoryio.engineio.MemoryMapTimeoutException;
import com.toddysoft.simulationbridge.factoryio.engineio.internal.Layout;
import com.toddysoft.simulationbridge.factoryio.engineio.internal.StringRecord;
import com.toddysoft.simulationbridge.factoryio.engineio.internal.Values;
import java.lang.foreign.MemorySegment;
import java.time.Duration;
import java.util.Objects;
import java.util.function.Function;

/**
 * Reads and writes single points directly in a {@link SharedMemory}, using the Engine I/O
 * encoding and bypassing any {@code MemoryMap}. Intended for tests and fakes that play the
 * Factory I/O side (see {@link HeapSharedMemory} for an example).
 *
 * <p>Every call takes and releases the shared memory's lock itself, waiting up to one second;
 * a timeout throws {@link MemoryMapTimeoutException}. Writes are raw: values are not validated
 * beyond what the encoding requires, and floats are written bit for bit.
 */
public final class RawMemoryAccess {

    private static final Duration TIMEOUT = Duration.ofSeconds(1);

    private final SharedMemory sharedMemory;

    public RawMemoryAccess(SharedMemory sharedMemory) {
        this.sharedMemory = Objects.requireNonNull(sharedMemory, "sharedMemory");
    }

    public void writeName(MemoryGroup group, DataType type, int address, String name) {
        String value = StringRecord.validate(name);
        locked(s -> {
            StringRecord.encode(s, Layout.elementOffset(group, type, check(type, address)), value);
            return null;
        });
    }

    public String readName(MemoryGroup group, DataType type, int address) {
        return locked(s -> StringRecord.decode(s, Layout.elementOffset(group, type, check(type, address))));
    }

    public void writeBit(MemoryGroup group, int address, boolean value) {
        locked(s -> {
            Values.setBit(s, offset(group, DataType.BIT, address), value);
            return null;
        });
    }

    public boolean readBit(MemoryGroup group, int address) {
        return locked(s -> Values.getBit(s, offset(group, DataType.BIT, address)));
    }

    /** Writes an unsigned byte (0–255). */
    public void writeByte(MemoryGroup group, int address, int value) {
        if (value < 0 || value > 255) {
            throw new IllegalArgumentException("byte value must be 0-255: " + value);
        }
        locked(s -> {
            Values.setByte(s, offset(group, DataType.BYTE, address), value);
            return null;
        });
    }

    public int readByte(MemoryGroup group, int address) {
        return locked(s -> Values.getByte(s, offset(group, DataType.BYTE, address)));
    }

    public void writeShort(MemoryGroup group, int address, short value) {
        locked(s -> {
            Values.setShort(s, offset(group, DataType.SHORT, address), value);
            return null;
        });
    }

    public short readShort(MemoryGroup group, int address) {
        return locked(s -> Values.getShort(s, offset(group, DataType.SHORT, address)));
    }

    public void writeInt(MemoryGroup group, int address, int value) {
        locked(s -> {
            Values.setInt(s, offset(group, DataType.INT, address), value);
            return null;
        });
    }

    public int readInt(MemoryGroup group, int address) {
        return locked(s -> Values.getInt(s, offset(group, DataType.INT, address)));
    }

    public void writeLong(MemoryGroup group, int address, long value) {
        locked(s -> {
            Values.setLong(s, offset(group, DataType.LONG, address), value);
            return null;
        });
    }

    public long readLong(MemoryGroup group, int address) {
        return locked(s -> Values.getLong(s, offset(group, DataType.LONG, address)));
    }

    public void writeFloat(MemoryGroup group, int address, float value) {
        locked(s -> {
            Values.setFloat(s, offset(group, DataType.FLOAT, address), value);
            return null;
        });
    }

    public float readFloat(MemoryGroup group, int address) {
        return locked(s -> Values.getFloat(s, offset(group, DataType.FLOAT, address)));
    }

    public void writeDouble(MemoryGroup group, int address, double value) {
        locked(s -> {
            Values.setDouble(s, offset(group, DataType.DOUBLE, address), value);
            return null;
        });
    }

    public double readDouble(MemoryGroup group, int address) {
        return locked(s -> Values.getDouble(s, offset(group, DataType.DOUBLE, address)));
    }

    public void writeString(MemoryGroup group, int address, String value) {
        String v = StringRecord.validate(value);
        locked(s -> {
            StringRecord.encode(s, offset(group, DataType.STRING, address), v);
            return null;
        });
    }

    public String readString(MemoryGroup group, int address) {
        return locked(s -> StringRecord.decode(s, offset(group, DataType.STRING, address)));
    }

    /** Writes raw .NET DateTime ticks (100 ns since 0001-01-01). */
    public void writeDateTimeTicks(MemoryGroup group, int address, long ticks) {
        locked(s -> {
            Values.setLong(s, offset(group, DataType.DATE_TIME, address), ticks);
            return null;
        });
    }

    public long readDateTimeTicks(MemoryGroup group, int address) {
        return locked(s -> Values.getLong(s, offset(group, DataType.DATE_TIME, address)));
    }

    /** Writes raw .NET TimeSpan ticks (100 ns). */
    public void writeTimeSpanTicks(MemoryGroup group, int address, long ticks) {
        locked(s -> {
            Values.setLong(s, offset(group, DataType.TIME_SPAN, address), ticks);
            return null;
        });
    }

    public long readTimeSpanTicks(MemoryGroup group, int address) {
        return locked(s -> Values.getLong(s, offset(group, DataType.TIME_SPAN, address)));
    }

    private static long offset(MemoryGroup group, DataType type, int address) {
        return Layout.valueOffset(group, type, check(type, address));
    }

    private static int check(DataType type, int address) {
        Objects.checkIndex(address, type.count());
        return address;
    }

    private <T> T locked(Function<MemorySegment, T> action) {
        LockResult result = sharedMemory.lock(TIMEOUT);
        if (result == LockResult.TIMED_OUT) {
            throw new MemoryMapTimeoutException("shared memory lock not acquired within " + TIMEOUT);
        }
        try {
            return action.apply(sharedMemory.segment());
        } finally {
            sharedMemory.unlock();
        }
    }
}
