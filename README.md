# ToddySoft Simulation Bridge

![oip-simulation.jpg](docs/img/oip-simulation.jpg)

Run a simulated machine or line against real PLCs. The bridge connects one simulation scene, from
[Open Industry Project](https://www.openindustryproject.org/) (OIP) or [Factory I/O](https://factoryio.com),
to as many PLCs as the scene needs, and copies values along mappings you draw in a browser: the scene's
sensors to PLC inputs, PLC outputs to the scene's actuators, and PLC values to other PLCs. It talks to
every PLC through the [Apache PLC4X](https://plc4x.apache.org) 1.0.0 API, so any PLC4X driver works:
Apache PLC4X's own, or ToddySoft Connect's (S7 with S7CommPlus, Secure ADS, UMAS, KNX and many more).

![simulation-bridge-ui.png](docs/img/simulation-bridge-ui.png)

```
  simulation scene                 ToddySoft Simulation Bridge               PLCs
  (OIP or Factory I/O)   sensors   ───────────────────────────    inputs     S7-1500
                         ───────►  mappings, scaling,          ───────────►  TwinCAT 3
                         ◄───────  expressions, watchdog       ◄───────────  M580, ...
                         actuators                              outputs
```

## What is here

- **[The bridge](bridge/README.md)**: a service with a web UI, shipped as a zip. Start here.
- **[Example: a multi-vendor production line](examples/multi-vendor-line/README.md)**: one OIP scene of
  three machines on a Siemens S7-1500, a Beckhoff TwinCAT 3 IPC and a Schneider M580, coupled PLC to PLC
  through the bridge. With the PLC programs, the bridge configuration and the simulator's tests.
- **Factory I/O support**, which the bridge uses for Factory I/O scenes and which is usable on its own:
  - two PLC4X drivers that make Factory I/O one more PLC4X endpoint, with one address syntax
    (`INPUT/FLOAT/0`, `name:Level meter`):
    [`factory-io-web`](factoryio-web-driver/README.md) over Factory I/O's Web API (any OS, same or another
    machine) and [`factory-io-shm`](factoryio-shm-driver/README.md) over Engine I/O shared memory (on the
    Factory I/O machine only, fastest);
  - [Engine I/O for Java](factoryio-engineio/README.md), the shared-memory library under `factory-io-shm`,
    with [runnable demos](factoryio-engineio-demos) and the [memory layout](docs/LAYOUT.md);
  - [a probe](factoryio-probe/README.md) that checks whether both drivers see a running scene the same way.

OIP needs no extra driver: the bridge talks to OIP's built-in Modbus TCP server with any `modbus-tcp`
driver (the distribution bundles one).

> **Unofficial.** Not affiliated with or endorsed by Real Games or the Open Industry Project. The Engine
> I/O modules are an independent Java port of the Engine I/O library from the
> [Factory I/O SDK](https://github.com/realgamessoftware/factoryio-sdk); see [NOTICE](NOTICE) for
> attribution.

## Quick start

```bash
./mvnw -pl distribution -am package          # or -Ptsc-drivers for the ToddySoft Connect drivers
unzip distribution/target/toddysoft-simulation-bridge-<version>.zip
toddysoft-simulation-bridge-<version>/bin/toddysoft-simulation-bridge --data ./data
```

Then open <http://localhost:8085>. The [bridge's README](bridge/README.md) explains the UI, how to connect
OIP or Factory I/O, the mapping rules and remote access.

## Building

```bash
./mvnw verify
```

builds and tests every module (Java 22 or newer; no Maven installation needed). The
`-Ptsc-drivers` profile of `distribution` needs the ToddySoft Connect artifacts in your local Maven
repository; they are not on Maven Central.

## Modules and licences

| Module                                                 | Licence                                    | What it is                                                                      |
|--------------------------------------------------------|--------------------------------------------|---------------------------------------------------------------------------------|
| `toddysoft-simulation-bridge`                          | [Apache 2.0](bridge/LICENSE)               | the bridge (Java 22+); depends on `plc4j-api` only                              |
| `toddysoft-simulation-bridge-dist`                     | [Apache 2.0](distribution/LICENSE)         | the bridge's zip with drivers; bundles both licences and a NOTICE; not deployed |
| `toddysoft-simulation-bridge-factoryio-web-driver`     | [Apache 2.0](factoryio-web-driver/LICENSE) | PLC4X driver `factory-io-web` (Java 21+)                                        |
| `toddysoft-simulation-bridge-factoryio-shm-driver`     | [Apache 2.0](factoryio-shm-driver/LICENSE) | PLC4X driver `factory-io-shm` (Java 22+, Windows)                               |
| `toddysoft-simulation-bridge-factoryio-engineio`       | [Ms-PL](factoryio-engineio/LICENSE)        | Engine I/O shared memory for Java (FFM, Java 22+)                               |
| `toddysoft-simulation-bridge-factoryio-engineio-demos` | [Ms-PL](factoryio-engineio-demos/LICENSE)  | runnable demos of Engine I/O for Java                                           |
| `toddysoft-simulation-bridge-factoryio-probe`          | [Apache 2.0](factoryio-probe/LICENSE)      | the probe; its jar bundles both licences and the NOTICE                         |

The Engine I/O modules are derived from the Factory I/O SDK and therefore Ms-PL; the other modules are
written from scratch and Apache 2.0. The shared-memory driver uses the Engine I/O library only as a
binary dependency. The build checks every source file's header per module (RAT for the Apache modules,
`SourceHeaderTest` for the Ms-PL ones).

The Web API driver is intended for donation to Apache PLC4X: it depends on no other module of this
repository (enforced by the build), targets Java 21 and uses only the PLC4X 1.0.0 API and SPI.
