<!--
  Copyright 2026 Christofer Dutz

  Licensed under the Apache License, Version 2.0 (the "License");
  you may not use this file except in compliance with the License.
  You may obtain a copy of the License at

      https://www.apache.org/licenses/LICENSE-2.0

  Unless required by applicable law or agreed to in writing, software
  distributed under the License is distributed on an "AS IS" BASIS,
  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
  See the License for the specific language governing permissions and
  limitations under the License.
-->
# ToddySoft Simulation Bridge

Drives one simulation scene, from the [Open Industry Project](https://www.openindustryproject.org/) (OIP)
or from [Factory I/O](https://factoryio.com), from several PLCs at once. To the simulator the bridge is
its PLC, and it fans the scene out to as many real PLCs as you need: each machine of a line can run on
its own PLC, from its own vendor. It connects to the scene and to every PLC through the
[Apache PLC4X](https://plc4x.apache.org) 1.0.0 API, and
copies values along mappings you draw in a browser: a line from a tag on one side to a tag on the
other. Sensors of the scene go to PLC inputs, PLC outputs go to the scene's actuators, and a PLC
tag can also feed a tag of another PLC.

The bridge has no driver-specific code. Every PLC4X driver on its class path works, from Apache
PLC4X or from elsewhere: S7, Modbus TCP, OPC UA, ADS and others. Each configuration names its
simulator (chosen in the header, never guessed):

- **Open Industry Project** through OIP's built-in Modbus TCP server and whichever `modbus-tcp` driver
  is installed (the distribution bundles one); see [Using the bridge with Open Industry
  Project](#using-the-bridge-with-open-industry-project).
- **Factory I/O** through one of the two Factory I/O drivers of this repository:
  [`factory-io-web`](../factoryio-web-driver/README.md) (Factory I/O's Web
  API, any OS) or [`factory-io-shm`](../factoryio-shm-driver/README.md)
  (shared memory, fastest, but only on the Factory I/O machine); see [Using the bridge with Factory
  I/O](#using-the-bridge-with-factory-io).

For a complete example, see [the multi-vendor line](../examples/multi-vendor-line/README.md): one OIP
scene whose three machines run on an S7-1500, a TwinCAT 3 IPC and an M580.

> **Unofficial.** Not affiliated with or endorsed by Real Games or the Open Industry Project.

## Requirements

- Java 22 or newer (`JAVA_HOME` or `java` on the `PATH`).
- The simulator:
  - **OIP:** the desktop app (Windows or Linux; external PLCs do not work in the web version), with
    its Modbus TCP server reachable from the bridge;
  - **Factory I/O:** the **Ultimate** edition (the trial includes it), with the Web API enabled
    (`app.web_server = True` in Factory I/O's console), or, for `factory-io-shm`, the bridge running
    on the same Windows machine, in the same user session and at the same elevation, with Factory
    I/O's driver set to **None**.
- The PLCs reachable over the network. The bridge is just one more client to them.

## Start

```bash
unzip toddysoft-simulation-bridge-<version>.zip
cd toddysoft-simulation-bridge-<version>
bin/toddysoft-simulation-bridge --data ./data          # Windows: bin\toddysoft-simulation-bridge.cmd --data .\data
```

Then open <http://localhost:8085>. Options:

| Option         | Default         | Meaning                                                    |
|----------------|-----------------|------------------------------------------------------------|
| `--data <dir>` | `./bridge-data` | data directory: `config.json`, `settings.json`, `drivers/` |
| `--port <n>`   | 8085            | HTTP port (overrides `settings.json`)                      |
| `set-password` |                 | sets the password for remote access (see below)            |

Exit codes: 0 normal stop, 1 error (for example the port is in use or the settings are invalid),
2 usage error. Stop the bridge with Ctrl+C. It closes its connections cleanly.

## The UI

- **Left: PLC connections** with their tags. **Right: the scene** with its inputs (sensors) and
  outputs (actuators). Each tag shows its live value.
- **Simulator** (header): Open Industry Project or Factory I/O. Switching pauses bridging and, after
  asking, removes the scene connection and the mappings to the scene; PLCs and their mappings stay.
- **+ Connection** adds a connection: a name, the role (PLC or scene, at most one scene), and the
  PLC4X connection string; for an OIP scene just host and port. The dialog lists the installed
  drivers. Examples:
  `s7://192.168.0.10`, `modbus-tcp://192.168.0.20`, `opcua:tcp://192.168.0.30:4840`,
  `factory-io-web://localhost`, `factory-io-web://10.211.55.8?allow-insecure=true`,
  `factory-io-shm://localhost`.
- **Tags** come from browsing when the driver can browse; the browse query (`*` by default) is a
  per-connection setting, because queries are driver-specific. Otherwise add a tag by its address,
  in the driver's own syntax (for example `%DB1.DBD0:REAL`, `holding-register:1:INT`). OIP's tags
  come from its exported I/O list; Factory I/O's from browsing, again every 5 s, so renamed tags show
  their new names. A PLC is browsed on connect and when you click **Browse again**.
- **Drag** from a tag's dot to another tag to create a mapping. While you drag, the tags that can take
  the line are highlighted. When a line is refused, the UI says why.
- **Click a line** to open its details: source and target values, state and cause, time of the last
  transfer, number of transfers, on/off switch, transformation editor, delete.
- **Click a connection** to open its details: state, the last error and the next attempt,
  capabilities (read, write, subscribe, browse), edit, browse again, delete (it lists the mappings
  that go with it and asks first). A failing connection is retried, first after 1 s, then after twice
  as long each time, up to 10 s. A connection that still says it is connected but answers every
  read and write with an error for 10 s is treated the same: the bridge closes and reopens it.
- **Header:** the simulator, Pause/Resume, the scene's state (OIP: how fast it is polled and how
  often its values change; Factory I/O: its run state, read from `INPUT/BIT/496` "FACTORY I/O
  (Running)" or the connection's `runStateTag`), **Watchdog**, **Measure**, Export and Import.
- **Watchdog:** when on, the scene actuators a PLC drives are switched off (`false`, `0`) once that PLC
  has not answered for the timeout (default 1000 ms), as the simulator would do with that PLC alone;
  the other PLCs carry on, and the actuators follow the PLC again when it answers. On by default for
  OIP, off for Factory I/O. Each PLC's health is shown either way.
- **Measure:** the latency of a round trip scene → PLC → scene. Pick the mapping of a sensor to a PLC
  and the mapping of that PLC's output back to an actuator, let the PLC copy the one to the other, and
  trigger the sensor a few times; the dialog shows median, 95th percentile and worst case of each leg.

Line colours: green is `ok`, dashed is `waiting`, `disabled` or `paused`, orange is `limited`
(a configured limit applied), dashed orange is `watchdog` (held off), red is `failing` (hover or click
for the cause).

## Using the bridge with Open Industry Project

OIP's desktop app (Windows or Linux; external PLCs do not work in the web version) has a Modbus TCP
server that a PLC polls. The bridge is that PLC, so OIP needs no changes. Modbus cannot browse: it knows
only numbered coils and registers, without names or types. So the bridge takes the scene's tags (name,
address, type, sensor or actuator) from the I/O list that OIP exports:

1. **In OIP:** wire the scene's sensors and actuators, then **Simulation > Assign I/O Addresses**:
   every wired tag gets an address (`%IX0.0` for bit sensors, `%QX0.0` for bit actuators, `%IW0` for
   word sensors, double words from `%ID50`/`%QD50`). Then **File > Export I/O List (.csv)**.
2. **In OIP:** **Simulation > Controller Properties…** → **Runs on: An external PLC**, connecting with
   **The PLC polls the simulator**, port 5020 (tick **Reachable from the network** if the bridge runs
   on another machine), and press Play.
3. **In the bridge:** choose **Open Industry Project** as the simulator, add the scene connection
   (**+ Connection**, role scene, host and port), and **Import I/O list…** with the exported file:
   give its path on the bridge's machine (remembered for **Re-import** and watched for changes) or
   upload it. Rows the bridge cannot carry (memory `%M`, bytes `%IB`, 64-bit `%IL`, malformed
   addresses, a word inside a double word) are listed with their line.
4. **Map** OIP's sensors to PLC inputs and PLC outputs to OIP's actuators.

When the scene changes, export again and **Re-import**: mappings stay with their tags (matched by
name, else by address), and new, removed, renamed, moved and re-typed tags are marked until you mark
them as seen. A removed tag stays with its mappings until you delete it or a later list brings it back.

The bridge polls OIP every 5 ms by default (2–100 ms), faster than OIP's own external-PLC path (20 ms);
the panel shows the poll interval it actually reaches and how often OIP's values change.

### Several PLCs on one OIP scene

OIP itself can run a scene with several controllers. A part's tag names its controller
(`Cell2::%IX0.0`; a tag without a name belongs to the default controller), and each controller runs
in the simulator or on an external PLC. An external one either serves its points on a Modbus port of
its own (the default controller on 5020, the next on 5021, ...) or connects to its PLC itself, over
Modbus TCP, S7 PUT/GET, ADS, EtherNet/IP, OPC UA or SLMP.

The bridge connects to one of these: the default controller, whose points **Export I/O List**
writes (the export leaves out the tags of other controllers). Behind it, the bridge can still spread
that controller's points over several PLCs. Other controllers of the same scene connect to their PLCs
through OIP directly. Use the bridge for a controller when you need what OIP's own links do not
offer: scaling and expressions on the way, a driver OIP does not have (for example symbolic access to
optimized S7 data blocks with ToddySoft Connect), or one value going to several PLCs.

An example: [the multi-vendor line](../examples/multi-vendor-line/README.md), one OIP scene whose three
machines run on an S7-1500, a TwinCAT 3 IPC and an M580, coupled PLC to PLC through the bridge.

**Where simulated sensors go in a real PLC:** a value written into the PLC's input image (`%I`) is
overwritten every cycle by the input cards at those addresses. Use input addresses no module occupies,
or memory/data-block areas, and use them in the PLC program. With an S7 PLC through ToddySoft
Connect, optimized data blocks can be addressed symbolically.

## Using the bridge with Factory I/O

Factory I/O talks to one PLC at a time; the bridge is that PLC and passes the scene on to several.

1. **In Factory I/O:** open the scene and either enable the Web API (`app.web_server = True` in the
   console) for `factory-io-web`, or set the driver to **None** for `factory-io-shm`.
2. **In the bridge:** choose **Factory I/O** as the simulator and add the scene connection, for example
   `factory-io-web://localhost`, `factory-io-web://<host>?allow-insecure=true` (the Web API has no
   authentication or encryption; see [its security notes](../factoryio-web-driver/README.md#security)),
   or `factory-io-shm://localhost`. There is no fallback between the two; the connection string decides.
3. **Map** the scene's sensors to PLC inputs and PLC outputs to the scene's actuators. The scene's tags
   come from browsing, are referenced by address (`INPUT/FLOAT/0`), and keep their mappings when you
   rename them in the scene.

Factory I/O exchanges its I/O once per rendered frame (about 17 ms at 60 FPS), so the scene is polled
at that rate. The watchdog is off by default for Factory I/O.

## Mapping rules

- A mapping has one source tag and one target tag on two different connections.
- Scene inputs (sensors) can only be sources and scene outputs (actuators) only targets. A PLC tag can
  be either, if the driver reports it readable or writable.
- Each target has at most one source. A source can feed many targets.
- Chains (A → B → C) are fine; a loop is refused, and the refusal lists the loop.
- Scene tags are referenced by address (OIP `%IX0.0`, Factory I/O `INPUT/FLOAT/0`), not by name, so
  renaming a tag in the scene keeps its mappings.
- The source is read by change-of-state subscription, plus a verification read once a second, when
  the driver supports it. Otherwise it is polled every `pollIntervalMs` (50 ms for PLCs; an OIP scene
  every 5 ms by default, a Factory I/O scene every 17 ms, one frame). Writes are coalesced per target: the latest value wins and nothing is lost
  at the end.

## Values, types and transformations

Values convert only when nothing is lost:

- booleans go to booleans, text to text, numbers to numbers;
- an integer target takes only whole numbers inside its range, so `13851.648` into an `INT` fails
  visibly instead of being rounded or clamped silently;
- anything else writes nothing and turns the line red with the value and the reason.

A mapping can transform the value on the way. Use either the structured steps, applied in this order:

| Step   | Effect                                                                    |
|--------|---------------------------------------------------------------------------|
| offset | `x + offset`                                                              |
| scale  | linear through two points `in1 → out1`, `in2 → out2` (extrapolates)       |
| round  | to the nearest whole number, half away from zero                          |
| invert | `not x` (booleans only)                                                   |

or an expression with `x` as the source value: `+ - * /`, `< <= > >= == !=`, `and or not`,
`min max abs round`, `true false`, numbers like `2764.8` or `1e3`; at most 500 characters. Examples:
`round(x * 2764.8)`, `x > 5.0`, `not x`, `min(max(x, 0), 100)`.

Optional **limits** (min and/or max) apply last. A clamped value is written and the line shows
`limited`. Example, a 0–10 V sensor of the scene to a Siemens analog value: scale `0 → 0, 10 → 27648`,
round, limits `0–27648`.

Syntax and type errors are refused when you save (the editor checks as you type). Division by zero
and similar problems at run time write nothing and are shown on the line.

## Data directory

| File                     | Content                                                                  |
|--------------------------|--------------------------------------------------------------------------|
| `config.json`            | connections, added tags, mappings, paused flag; exported and imported    |
| `settings.json`          | port, bind address, remote access, TLS key store, password hash; never exported |
| `drivers/`               | extra driver jars (see below)                                            |
| `config.json.damaged-*`  | a copy of an unreadable `config.json`, kept when an import replaced it   |

Both files are written atomically (a temporary file, then a rename) with permissions 600 on
macOS and Linux. A change is on disk before the UI shows it as saved. If `config.json` cannot be
read at start, the bridge does not bridge anything. It shows the reason (file, line and column)
and leaves the file untouched until you fix it or import a configuration.

**Export** downloads `config.json` *with* the passwords in the connection strings, so that a setup
can move to another machine. The UI warns before the download; keep the file as safe as the
bridge itself. Everywhere else (UI, API, log) secrets in connection strings show as `***`.
**Import** checks everything first and replaces nothing if any part is wrong. A connection string
with `***` keeps the password stored for the connection with the same id.

## Remote access

By default the UI answers only on this machine (`127.0.0.1`, and only requests for a loopback host
name, which blocks DNS rebinding). The bridge refuses to listen on another address while remote
access is off. To open it to the network:

1. `bin/toddysoft-simulation-bridge set-password --data ./data` asks for a password (at least 8 characters,
   twice, not echoed) and stores only a PBKDF2 hash (600,000 iterations) in `settings.json`.
2. Create a key store for HTTPS, for example a self-signed one:
   `keytool -genkeypair -alias bridge -keyalg EC -groupname secp256r1 -dname CN=bridge.local -ext SAN=DNS:bridge.local,IP:192.168.0.5 -validity 825 -keystore data/bridge.p12 -storetype PKCS12`
3. Edit `settings.json`:

   ```json
   {
     "http": {"port": 8085, "bind": "0.0.0.0"},
     "remote": {"enabled": true, "allowHttp": false},
     "tls": {"keyStore": "bridge.p12", "keyStorePassword": "…", "keyStoreType": "PKCS12"},
     "auth": {"passwordHash": "pbkdf2-sha256$600000$…", "sessionTimeoutMinutes": 480}
   }
   ```

4. Restart the bridge. It now serves HTTPS only (TLS 1.3/1.2) and every page and API call needs a
   login.

Details and risks:

- There is one account. Sessions end after `sessionTimeoutMinutes` without activity, when the bridge
  restarts, and when the password changes (also while it runs).
- After a wrong password the same client must wait 1 s, then 2, 4, … up to 30 s. Every failed login
  is logged as a warning.
- Without a password, or without a key store, remote access refuses to start and says why.
  `remote.allowHttp: true` allows plain HTTP as an explicit downgrade, with a warning on every start.
  The password and all values then cross the network unencrypted. Use it only on a network you
  control.
- Anyone who can log in can change what your PLCs receive. The scene is a simulation, but the
  PLCs may be real.

## Adding drivers

Any PLC4X 1.0.0 driver works without code changes. Put its jar and the jars it needs:

- into the distribution's `drivers/` directory (on the class path, loaded at start), or
- into `<data>/drivers/` (loaded at start by a separate class loader).

Then restart. The connection dialog lists the installed protocols, and a connection whose driver is
missing shows `driver-missing` with the protocol it needs. The distribution bundles the Factory I/O
drivers and PLC4X's S7, Modbus, OPC UA, ADS and simulated drivers.

Two drivers with the same protocol code (for example two `s7` drivers) cannot be installed together:
PLC4X refuses to start ("Multiple driver implementations available for protocol code"). To use
another implementation, remove the bundled one from `drivers/` first.

**ToddySoft Connect drivers.** `./mvnw -pl distribution -am package -Ptsc-drivers` builds
`toddysoft-simulation-bridge-<version>-tsc.zip`, which has every standard ToddySoft Connect driver
(its `driver-all` package, version `tsc.version` in the root POM) instead of PLC4X's:
besides S7 (including S7CommPlus), ADS (including Secure ADS), Modbus and OPC UA, also UMAS, KNXnet/IP,
EtherNet/IP, BACnet/IP, PROFINET, EtherCAT, IEC 60870 and 61850, MTConnect and more. Where PLC4X has the
protocol too, they use the same protocol codes (`s7`, `ads`, `modbus-tcp`, `opcua`, …), so connection
strings stay the same; the connection dialog lists every installed protocol. The ToddySoft
Connect artifacts must be in your local Maven repository (they are not on Maven Central). They are
licensed under the ToddySoft Proprietary License and check their licence at run time; the zip's
`NOTICE` says so.

## Unattended start

**In general** the bridge runs well as a service (Windows service wrapper, launchd, systemd): it needs
no desktop session, only network access to the simulator and the PLCs. Point `--data` at a fixed
directory. This holds for OIP and for Factory I/O through `factory-io-web`.

**Windows with `factory-io-shm`** is the exception. The bridge must run in the same user session as
Factory I/O, so start it at logon, not as a Windows service:

```bat
schtasks /Create /TN "Factory IO bridge" /SC ONLOGON /IT /RL LIMITED ^
  /TR "\"C:\toddysoft-simulation-bridge\bin\toddysoft-simulation-bridge.cmd\" --data C:\toddysoft-simulation-bridge\data"
```

Use `/RL HIGHEST` instead of `/RL LIMITED` only if Factory I/O runs elevated (the elevation must
match).

The log goes to standard error, with timestamps; `conf/simplelogger.properties` sets levels and
format. It records connects and disconnects, failures (once per transition), configuration changes and
logins, never individual values or passwords. One PLC4X logger (`TagBatch`, the subscription emulation
of drivers like `simulated`) is set to errors only, because it warns on every overlapping poll tick.

## Limitations

- One scene (OIP or Factory I/O) per bridge. One user account.
- With the watchdog off, no substitute values when a connection fails: targets keep their last value,
  and the affected lines show `failing` until it is back. With it on, only a stale PLC's scene
  actuators are switched off; nothing else is ever written in a PLC's place.
- OIP: only what its Modbus server carries (bits, 16- and 32-bit values); the tags come from its
  exported I/O list, not from the running simulation. One OIP controller per bridge: the default one.
- Only what the PLC4X drivers offer: no arrays or structures on the scene side.
- Live values in the UI are refreshed four times a second. Latency is measured per line (last
  transfer time), not graphed.

## Building

```bash
./mvnw -pl distribution -am verify
```

builds and tests the bridge and creates `distribution/target/toddysoft-simulation-bridge-<version>.zip`.
The bridge module depends only on `plc4j-api` (the build fails if a driver or the PLC4X SPI shows up
outside test scope). Its tests use PLC4X's simulated driver, an in-memory test driver and the fake
Factory I/O of the Web API driver.

## Licence

Apache License, Version 2.0 ([LICENSE](LICENSE)). The distribution also bundles
`toddysoft-simulation-bridge-factoryio-engineio` (Ms-PL) and third-party libraries; its `NOTICE` lists them with their licences.
