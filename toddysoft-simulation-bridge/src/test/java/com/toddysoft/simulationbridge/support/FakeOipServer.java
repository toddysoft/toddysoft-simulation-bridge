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

package com.toddysoft.simulationbridge.support;

import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * A stand-in for Open Industry Project's Modbus TCP server ("The PLC polls the simulator"): discrete
 * inputs and input registers hold the scene's sensors, coils and holding registers its actuators; points
 * are 0-based protocol addresses, the unit id is ignored, 32-bit values are stored low word first.
 * Function codes 1, 2, 3, 4, 5, 6, 15 and 16.
 *
 * <p>Tests set sensors with the {@code set…} methods and read what the bridge wrote with the getters.
 * With {@link #refreshEvery(Duration)}, sensor changes become visible only at the next refresh, as OIP
 * copies its simulation into the server image periodically. Every request is recorded ({@link #requests()}).
 * {@link #hang(boolean)} makes the server accept requests without answering. Thread-safe.
 */
public final class FakeOipServer implements AutoCloseable {

    /** A request as the server received it. */
    public record Request(int function, int start, int count, long nanos) {
    }

    private static final int POINTS = 65536;

    private final ServerSocket server;
    private final boolean[] discreteInputs = new boolean[POINTS];
    private final boolean[] coils = new boolean[POINTS];
    private final int[] inputRegisters = new int[POINTS];
    private final int[] holdingRegisters = new int[POINTS];
    /** Sensor changes waiting for the next refresh (when refreshing periodically). */
    private final List<Runnable> staged = new ArrayList<>();
    private final List<Request> requests = new CopyOnWriteArrayList<>();
    private final List<Socket> clients = new CopyOnWriteArrayList<>();
    private final AtomicBoolean hanging = new AtomicBoolean();
    private final Thread acceptor;
    private volatile ScheduledExecutorService refresher;
    private volatile boolean closed;

    private FakeOipServer() throws IOException {
        server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        acceptor = Thread.ofPlatform().daemon().name("fake-oip-accept").start(this::accept);
    }

    /** Starts a server on an ephemeral loopback port. */
    public static FakeOipServer start() throws IOException {
        return new FakeOipServer();
    }

    public int port() {
        return server.getLocalPort();
    }

    /** The OIP scene's connection string for this server (as the UI builds it). */
    public String connectionString() {
        return "modbus-tcp://127.0.0.1:" + port() + "?default-payload-byte-order=LITTLE_ENDIAN_BYTE_SWAP"
            + "&ping-address=coil:1";
    }

    /** From now on, sensor changes become visible to clients only at refreshes this far apart. */
    public void refreshEvery(Duration interval) {
        ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(r ->
            Thread.ofPlatform().daemon().name("fake-oip-refresh").unstarted(r));
        executor.scheduleAtFixedRate(this::refresh, interval.toNanos(), interval.toNanos(), TimeUnit.NANOSECONDS);
        refresher = executor;
    }

    private void refresh() {
        synchronized (this) {
            staged.forEach(Runnable::run);
            staged.clear();
        }
    }

    /** {@code true}: requests are read but not answered (a hung OIP); {@code false}: answered again. */
    public void hang(boolean hang) {
        hanging.set(hang);
    }

    // ---------------------------------------------------------------------------------------------
    // The image
    // ---------------------------------------------------------------------------------------------

    public void setDiscreteInput(int point, boolean value) {
        sensor(() -> discreteInputs[point] = value);
    }

    public void setInputRegister(int point, int value) {
        sensor(() -> inputRegisters[point] = value & 0xFFFF);
    }

    /** A 32-bit value in two input registers, low word first. */
    public void setInputRegisters32(int point, int bits) {
        sensor(() -> {
            inputRegisters[point] = bits & 0xFFFF;
            inputRegisters[point + 1] = (bits >>> 16) & 0xFFFF;
        });
    }

    public void setInputReal(int point, float value) {
        setInputRegisters32(point, Float.floatToRawIntBits(value));
    }

    private synchronized void sensor(Runnable change) {
        if (refresher == null) {
            change.run();
        } else {
            staged.add(change);
        }
    }

    public synchronized boolean coil(int point) {
        return coils[point];
    }

    public synchronized int holdingRegister(int point) {
        return holdingRegisters[point];
    }

    /** A 32-bit value from two holding registers, low word first. */
    public synchronized int holdingRegisters32(int point) {
        return (holdingRegisters[point + 1] << 16) | holdingRegisters[point];
    }

    public float holdingReal(int point) {
        return Float.intBitsToFloat(holdingRegisters32(point));
    }

    /** All requests received so far, in order. */
    public List<Request> requests() {
        return List.copyOf(requests);
    }

    public void clearRequests() {
        requests.clear();
    }

    // ---------------------------------------------------------------------------------------------
    // Modbus TCP
    // ---------------------------------------------------------------------------------------------

    private void accept() {
        while (!closed) {
            try {
                Socket client = server.accept();
                client.setTcpNoDelay(true);
                clients.add(client);
                Thread.ofPlatform().daemon().name("fake-oip-client").start(() -> serve(client));
            } catch (IOException e) {
                if (!closed) {
                    throw new IllegalStateException(e);
                }
            }
        }
    }

    private void serve(Socket client) {
        try (client; DataInputStream in = new DataInputStream(client.getInputStream());
             OutputStream out = client.getOutputStream()) {
            while (!closed) {
                int transaction = in.readUnsignedShort();
                in.readUnsignedShort(); // protocol id
                int length = in.readUnsignedShort();
                int unit = in.readUnsignedByte();
                byte[] pdu = new byte[length - 1];
                in.readFully(pdu);
                byte[] answer = handle(ByteBuffer.wrap(pdu));
                if (hanging.get()) {
                    continue;
                }
                ByteBuffer frame = ByteBuffer.allocate(7 + answer.length);
                frame.putShort((short) transaction).putShort((short) 0).putShort((short) (answer.length + 1))
                    .put((byte) unit).put(answer);
                out.write(frame.array());
                out.flush();
            }
        } catch (EOFException e) {
            // client closed
        } catch (IOException e) {
            if (!closed) {
                clients.remove(client);
            }
        }
    }

    private byte[] handle(ByteBuffer pdu) {
        int function = pdu.get() & 0xFF;
        int start = pdu.getShort() & 0xFFFF;
        int count = function == 5 || function == 6 ? 1 : pdu.getShort() & 0xFFFF;
        requests.add(new Request(function, start, count, System.nanoTime()));
        if (start + count > POINTS) {
            return new byte[] {(byte) (function | 0x80), 2};
        }
        synchronized (this) {
            return switch (function) {
                case 1 -> bits(function, coils, start, count);
                case 2 -> bits(function, discreteInputs, start, count);
                case 3 -> registers(function, holdingRegisters, start, count);
                case 4 -> registers(function, inputRegisters, start, count);
                case 5 -> {
                    int value = pdu.getShort() & 0xFFFF;
                    coils[start] = value == 0xFF00;
                    yield ByteBuffer.allocate(5).put((byte) 5).putShort((short) start).putShort((short) value).array();
                }
                case 6 -> {
                    int value = pdu.getShort() & 0xFFFF;
                    holdingRegisters[start] = value;
                    yield ByteBuffer.allocate(5).put((byte) 6).putShort((short) start).putShort((short) value).array();
                }
                case 15 -> {
                    pdu.get(); // byte count
                    byte[] packed = new byte[(count + 7) / 8];
                    pdu.get(packed);
                    for (int i = 0; i < count; i++) {
                        coils[start + i] = (packed[i / 8] & (1 << (i % 8))) != 0;
                    }
                    yield ByteBuffer.allocate(5).put((byte) 15).putShort((short) start).putShort((short) count).array();
                }
                case 16 -> {
                    pdu.get(); // byte count
                    for (int i = 0; i < count; i++) {
                        holdingRegisters[start + i] = pdu.getShort() & 0xFFFF;
                    }
                    yield ByteBuffer.allocate(5).put((byte) 16).putShort((short) start).putShort((short) count).array();
                }
                default -> new byte[] {(byte) (function | 0x80), 1};
            };
        }
    }

    private static byte[] bits(int function, boolean[] image, int start, int count) {
        byte[] packed = new byte[(count + 7) / 8];
        for (int i = 0; i < count; i++) {
            if (image[start + i]) {
                packed[i / 8] |= (byte) (1 << (i % 8));
            }
        }
        return ByteBuffer.allocate(2 + packed.length).put((byte) function).put((byte) packed.length).put(packed).array();
    }

    private static byte[] registers(int function, int[] image, int start, int count) {
        ByteBuffer answer = ByteBuffer.allocate(2 + 2 * count).put((byte) function).put((byte) (2 * count));
        for (int i = 0; i < count; i++) {
            answer.putShort((short) image[start + i]);
        }
        return answer.array();
    }

    @Override
    public void close() throws IOException {
        closed = true;
        ScheduledExecutorService executor = refresher;
        if (executor != null) {
            executor.shutdownNow();
        }
        server.close();
        for (Socket client : clients) {
            client.close();
        }
        try {
            acceptor.join(1000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
