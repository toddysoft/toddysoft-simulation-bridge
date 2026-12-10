# Engine I/O for Java (toddysoft-simulation-bridge-factoryio-engineio)

Java package `com.toddysoft.simulationbridge.factoryio.engineio`: gives a Java application on the same
Windows machine as [Factory I/O](https://factoryio.com) direct access to Factory I/O's I/O points through
the shared memory used by the Engine I/O library of the
[Factory I/O SDK](https://github.com/realgamessoftware/factoryio-sdk). It is byte-compatible with
`Engine IO.dll` 1.0.0; the layout is described in [docs/LAYOUT.md](../docs/LAYOUT.md). The `factory-io-shm`
PLC4X driver ([its README](../factoryio-shm-driver/README.md)) is built on it.

> **Unofficial.** Not affiliated with or endorsed by Real Games. This module is an independent Java port
> of the Engine I/O library of the Factory I/O SDK and therefore licensed under the Ms-PL
> ([LICENSE](LICENSE)); see [NOTICE](../NOTICE) for attribution.


## Requirements

- Java 22 or newer (uses the FFM API, no JNI/JNA, no dependencies)
- At runtime: Windows, with Factory I/O **Ultimate** (the SDK features need it; the 30-day trial
  includes Ultimate)
- In Factory I/O, set the driver to **None** (in the Drivers window) when the I/O is driven only
  through this library
- Run your program in the **same Windows session and at the same elevation** as Factory I/O

## Usage

```java
try (MemoryMap map = MemoryMap.open()) {
    map.update();                                          // read everything once
    MemoryBit sensor = map.bit(MemoryGroup.INPUT, "Diffuse Sensor 1").orElseThrow();
    MemoryBit conveyor = map.bit(MemoryGroup.OUTPUT, 0);

    map.addListener(MemoryGroup.INPUT, changes -> {
        for (ValueChange c : changes.values()) {
            System.out.println(c.name() + " -> " + c.newValue());
        }
    });

    try (MemoryMapPoller poller = MemoryMapPoller.start(map, Duration.ofMillis(10), Throwable::printStackTrace)) {
        conveyor.set(true);                                // from any thread
        Thread.sleep(5_000);
    }
}
```

- Points are stable objects per (group, type, address): `MemoryGroup.INPUT/OUTPUT/MEMORY` and ten
  data types, from `bit` to `timeSpan`. Look them up by address or by the tag name Factory I/O
  assigned (`Optional`, as of the last `update()`).
- Getters and setters only touch a local cache. `update()` writes your changes and reads everything
  else; a value you set wins over a concurrent change in shared memory.
- Listeners receive immutable `MemoryChanges` (name and value changes with old and new values),
  per group, after each `update()`. The first update reports the initial state.
- `isRunning()`, `setRun(...)`, `timeScale()`, `setCameraIndex(...)` and friends wrap the
  reserved addresses.
- `clear()` is **destructive**: it wipes all names and values, including Factory I/O's tag names.

Grant native access to the library, or Java prints a warning (and future JDKs may refuse):

```
java --enable-native-access=com.toddysoft.simulationbridge.factoryio.engineio ...   # module path
java --enable-native-access=ALL-UNNAMED ...                    # class path
```

### Threading model

- Getters, setters, lookups and listener registration are thread-safe and never block on shared
  memory. A set racing an `update()` is written by that update or the next; no write is lost.
- `update()` calls are serialized. Use one updating thread, such as a `MemoryMapPoller`.
- `update()` holds Factory I/O's mutex only to write changed points and copy memory; diffing and
  listeners run afterwards, on the updating thread.
- The Win32 mutex belongs to an OS thread, so `update()` must run on a **platform** thread; it throws
  on a virtual thread.
- On Windows the default timer granularity is about 15.6 ms, so poll intervals below that are
  effectively rounded up.

### Failure behaviour

Errors are exceptions, not silent no-ops:
- `MemoryMapTimeoutException` if the mutex isn't acquired within the lock timeout (default 1000 ms).
  Your pending writes stay pending.
- `MemoryMapException` for Win32 failures, with the error code and a hint.
- `IllegalArgumentException` for out-of-range values or names/strings over 64 UTF-16 units.
- `IllegalStateException` after `close()`.
- A mutex abandoned by a crashed process is treated as acquired and reported via
  `abandonedCount()` and an optional handler.

### Testing without Windows

`HeapSharedMemory` is an in-memory stand-in for the shared memory, and `RawMemoryAccess` reads and
writes points the way Factory I/O does. Together they let you test code built on `MemoryMap` on
any OS (see `FakeFactoryIoExampleTest`).

## Demos

Build once from the repository root (no Maven installation needed):

```
./mvnw verify          # macOS/Linux
mvnw.cmd verify        # Windows
```

Then copy `factoryio-engineio-demos/target/toddysoft-simulation-bridge-factoryio-engineio-demos.jar` to the Windows machine and run it with Java 22+
(no extra flags needed):

| Command                                                                                               | Scene (driver: None) | What it does                                                                 |
|-------------------------------------------------------------------------------------------------------|----------------------|------------------------------------------------------------------------------|
| `java -jar toddysoft-simulation-bridge-factoryio-engineio-demos.jar read`                                       | `SDK Read Sample`    | Reads Diffuse Sensor 1 (inputs bit 0) once                                   |
| `java -jar toddysoft-simulation-bridge-factoryio-engineio-demos.jar write`                                      | `SDK Write Sample`   | Toggles the roller conveyor 10 times                                         |
| `java -jar toddysoft-simulation-bridge-factoryio-engineio-demos.jar events`                                     | any                  | Prints name/value changes until Enter                                        |
| `java -jar toddysoft-simulation-bridge-factoryio-engineio-demos.jar rate [opts]`                                | any running scene    | Measures update rate, mutex timing and exchange period                       |
| `java -jar toddysoft-simulation-bridge-factoryio-engineio-demos.jar set <group> <type> <name\|address> <value>` | any                  | Writes one point and reads it back, e.g. `set output float "Fill valve" 5.0` |

The SDK sample scenes are in the SDK repository under `samples/Saved Scenes/`.

`rate` options: `--duration <s>` (30), `--interval-us <n>` (1000), `--csv <file>`, `--top <n>` (5),
`--contention-us <n>` (20). Besides value changes, `rate` estimates Factory I/O's exchange period from
mutex contention; use `--interval-us 100` for that. Measured so far: Factory I/O exchanges once per
rendered frame, a median of 16.97 ms at full speed (see [docs/LAYOUT.md](../docs/LAYOUT.md)).
It busy-polls one CPU core while it runs. The median interval between changes of an analog sensor is
Factory I/O's simulation step period.

## Limitations

- Windows only at runtime. The objects live in the session-local namespace, so a Windows service
  (session 0) can't see a desktop Factory I/O.
- Compatible with the layout of `Engine IO.dll` 1.0.0. The memory has no version field; an
  incompatible, smaller mapping is detected and rejected when opening.
