# ToddySoft Simulation Bridge

Drive a [Factory I/O](https://factoryio.com) or [Open Industry Project](https://www.openindustryproject.org/)
scene from several real PLCs, and access Factory I/O's simulation I/O from Java:

- **[toddysoft-simulation-bridge](toddysoft-simulation-bridge/README.md)**: a service with a web UI that drives one scene
  from several PLCs (any PLC4X driver): draw lines from tag to tag, optionally with scaling or an
  expression; for OIP it imports the scene's exported I/O list and talks to OIP's Modbus server.
  Shipped as a zip by `toddysoft-simulation-bridge-dist`.
- **toddysoft-simulation-bridge-factoryio-engineio** (Java package `com.toddysoft.simulationbridge.factoryio.engineio`): a small library that gives a Java application on the same Windows machine direct
  access to Factory I/O's I/O points through the shared memory used by the Engine I/O library of the
  Factory I/O SDK (byte-compatible with `Engine IO.dll` 1.0.0; layout in
  [docs/LAYOUT.md](docs/LAYOUT.md)). Described below.
- **Two PLC4X 1.0.0 drivers** that make Factory I/O one more PLC4X endpoint, with one address syntax
  (`INPUT/FLOAT/0`, `name:Level meter`):
  - [`factory-io-web`](toddysoft-simulation-bridge-factoryio-web-driver/README.md) over Factory I/O's Web API: any operating
    system, same or another machine;
  - [`factory-io-shm`](toddysoft-simulation-bridge-factoryio-shm-driver/README.md) over Engine I/O shared memory (via
    engineio): the Factory I/O machine only, fastest.
- **[toddysoft-simulation-bridge-factoryio-probe](toddysoft-simulation-bridge-factoryio-probe/README.md)**: one jar that checks whether both drivers see the
  running scene the same way, tests a write through each and times the Web API.

> **Unofficial.** Not affiliated with or endorsed by Real Games. The Engine I/O modules are an
> independent Java port of the Engine I/O library from the
> [Factory I/O SDK](https://github.com/realgamessoftware/factoryio-sdk); see [NOTICE](NOTICE) for
> attribution.

## Modules and licences

| Module                                       | Licence                                                      | What it is                                                                      |
|----------------------------------------------|--------------------------------------------------------------|---------------------------------------------------------------------------------|
| `toddysoft-simulation-bridge-factoryio-engineio`       | [Ms-PL](toddysoft-simulation-bridge-factoryio-engineio/LICENSE)        | Engine I/O shared memory for Java (FFM, Java 22+)                               |
| `toddysoft-simulation-bridge-factoryio-engineio-demos` | [Ms-PL](toddysoft-simulation-bridge-factoryio-engineio-demos/LICENSE)  | runnable demos of engineio                                                      |
| `toddysoft-simulation-bridge-factoryio-web-driver`     | [Apache 2.0](toddysoft-simulation-bridge-factoryio-web-driver/LICENSE) | PLC4X driver `factory-io-web` (Java 21+)                                        |
| `toddysoft-simulation-bridge-factoryio-shm-driver`     | [Apache 2.0](toddysoft-simulation-bridge-factoryio-shm-driver/LICENSE) | PLC4X driver `factory-io-shm` (Java 22+, Windows)                               |
| `toddysoft-simulation-bridge-factoryio-probe`          | [Apache 2.0](toddysoft-simulation-bridge-factoryio-probe/LICENSE)      | the probe; its jar bundles both licences and the NOTICE                         |
| `toddysoft-simulation-bridge`                | [Apache 2.0](toddysoft-simulation-bridge/LICENSE)            | the multi-PLC bridge (Java 22+); depends on `plc4j-api` only                    |
| `toddysoft-simulation-bridge-dist`           | [Apache 2.0](toddysoft-simulation-bridge-dist/LICENSE)       | the bridge's zip with drivers; bundles both licences and a NOTICE; not deployed |

The Engine I/O modules (`toddysoft-simulation-bridge-factoryio-engineio`, `toddysoft-simulation-bridge-factoryio-engineio-demos`) are derived from the
Factory I/O SDK and therefore Ms-PL; the other modules are written from scratch and Apache 2.0. The
shared-memory driver uses `toddysoft-simulation-bridge-factoryio-engineio` only as a binary dependency. The build checks every source file's header per module (RAT for the Apache modules,
`SourceHeaderTest` for the Ms-PL ones).

The Web API driver is intended for donation to [Apache PLC4X](https://plc4x.apache.org): it depends on
no other module of this repository (enforced by the build), targets Java 21 and uses only the PLC4X
1.0.0 API and SPI.

## The PLC4X drivers

```java
try (PlcConnection connection = PlcDriverManager.getDefault().getConnectionFactory()
        .getConnection("factory-io-web://localhost")) {        // or factory-io-shm://localhost
    float level = connection.readRequestBuilder().addTagAddress("level", "name:Level meter")
        .build().execute().get().getFloat("level");
}
```

Both support read, write, change-of-state and cyclic subscriptions and browsing. Factory I/O's Web
API has no authentication: plain HTTP to another machine needs `?allow-insecure=true` (see the
[Web API driver's security notes](toddysoft-simulation-bridge-factoryio-web-driver/README.md#security)). There is no fallback
between the drivers; the connection string decides.

## toddysoft-simulation-bridge-factoryio-engineio

### Requirements

- Java 22 or newer (uses the FFM API, no JNI/JNA, no dependencies)
- At runtime: Windows, with Factory I/O **Ultimate** (the SDK features need it; the 30-day trial
  includes Ultimate)
- In Factory I/O, set the driver to **None** (in the Drivers window) when the I/O is driven only
  through this library
- Run your program in the **same Windows session and at the same elevation** as Factory I/O

### Usage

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

#### Threading model

- Getters, setters, lookups and listener registration are thread-safe and never block on shared
  memory. A set racing an `update()` is written by that update or the next; no write is lost.
- `update()` calls are serialized. Use one updating thread, such as a `MemoryMapPoller`.
- `update()` holds Factory I/O's mutex only to write changed points and copy memory; diffing and
  listeners run afterwards, on the updating thread.
- The Win32 mutex belongs to an OS thread, so `update()` must run on a **platform** thread; it throws
  on a virtual thread.
- On Windows the default timer granularity is about 15.6 ms, so poll intervals below that are
  effectively rounded up.

#### Failure behaviour

Errors are exceptions, not silent no-ops:
- `MemoryMapTimeoutException` if the mutex isn't acquired within the lock timeout (default 1000 ms).
  Your pending writes stay pending.
- `MemoryMapException` for Win32 failures, with the error code and a hint.
- `IllegalArgumentException` for out-of-range values or names/strings over 64 UTF-16 units.
- `IllegalStateException` after `close()`.
- A mutex abandoned by a crashed process is treated as acquired and reported via
  `abandonedCount()` and an optional handler.

#### Testing without Windows

`HeapSharedMemory` is an in-memory stand-in for the shared memory, and `RawMemoryAccess` reads and
writes points the way Factory I/O does. Together they let you test code built on `MemoryMap` on
any OS (see `FakeFactoryIoExampleTest`).

### Demos

Build once (no Maven installation needed):

```
./mvnw verify          # macOS/Linux
mvnw.cmd verify        # Windows
```

Then copy `toddysoft-simulation-bridge-factoryio-engineio-demos/target/toddysoft-simulation-bridge-factoryio-engineio-demos.jar` to the Windows machine and run it with Java 22+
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
rendered frame, a median of 16.97 ms at full speed (see [docs/LAYOUT.md](docs/LAYOUT.md)).
It busy-polls one CPU core while it runs. The median interval between changes of an analog sensor is
Factory I/O's simulation step period.

### Limitations

- Windows only at runtime. The objects live in the session-local namespace, so a Windows service
  (session 0) can't see a desktop Factory I/O.
- Compatible with the layout of `Engine IO.dll` 1.0.0. The memory has no version field; an
  incompatible, smaller mapping is detected and rejected when opening.
