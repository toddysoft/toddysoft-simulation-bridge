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
# Factory I/O multi-PLC bridge

Drives one [Factory I/O](https://factoryio.com) scene from several PLCs at once. The bridge connects
to the scene and to every PLC through the [Apache PLC4X](https://plc4x.apache.org) 1.0.0 API, and
copies values along mappings you draw in a browser: a line from a tag on one side to a tag on the
other. Sensors of the scene go to PLC inputs, PLC outputs go to the scene's actuators, and a PLC
tag can also feed a tag of another PLC.

The bridge has no driver-specific code. Every PLC4X driver on its class path works, from Apache
PLC4X or from elsewhere: S7, Modbus TCP, OPC UA, ADS and others. The scene connection uses one of
the two Factory I/O drivers of this repository:

- [`factory-io-web`](../toddysoft-simulation-bridge-factoryio-web-driver/README.md): Factory I/O's Web API, any OS;
- [`factory-io-shm`](../toddysoft-simulation-bridge-factoryio-shm-driver/README.md): shared memory, fastest, but only on the
  Factory I/O machine.

> **Unofficial.** Not affiliated with or endorsed by Real Games.

## Requirements

- Java 22 or newer (`JAVA_HOME` or `java` on the `PATH`).
- Factory I/O **Ultimate** (the trial includes it), with one of:
  - the Web API enabled (`app.web_server = True` in Factory I/O's console);
  - for `factory-io-shm`, the bridge running on the same Windows machine, in the same user session
    and at the same elevation, with Factory I/O's driver set to **None**.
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

- **Left: PLC connections** with their tags. **Right: the Factory I/O scene** with its inputs
  (sensors) and outputs (actuators). Each tag shows its live value.
- **+ Connection** adds a connection: a name, the role (PLC or Factory I/O scene, at most one scene),
  and the PLC4X connection string. The dialog lists the installed drivers. Examples:
  `s7://192.168.0.10`, `modbus-tcp://192.168.0.20`, `opcua:tcp://192.168.0.30:4840`,
  `factory-io-web://localhost`, `factory-io-web://10.211.55.8?allow-insecure=true`,
  `factory-io-shm://localhost`.
- **Tags** come from browsing when the driver can browse; the browse query (`*` by default) is a
  per-connection setting, because queries are driver-specific. Otherwise add a tag by its address,
  in the driver's own syntax (for example `%DB1.DBD0:REAL`, `holding-register:1:INT`). The
  scene's tags always come from browsing. The scene is browsed again every 5 s, so renamed tags show
  their new names. A PLC is browsed on connect and when you click **Browse again**.
- **Drag** from a tag's dot to another tag to create a mapping. While you drag, the tags that can take
  the line are highlighted. When a line is refused, the UI says why.
- **Click a line** to open its details: source and target values, state and cause, time of the last
  transfer, number of transfers, on/off switch, transformation editor, delete.
- **Click a connection** to open its details: state, the last error and the next attempt,
  capabilities (read, write, subscribe, browse), edit, browse again, delete (it lists the mappings
  that go with it and asks first).
- **Header:** Pause/Resume, the scene's run state (read from `INPUT/BIT/496`,
  "FACTORY I/O (Running)", or the connection's `runStateTag`), Export and Import.

Line colours: green is `ok`, dashed is `waiting`, `disabled` or `paused`, orange is `limited`
(a configured limit applied), red is `failing` (hover or click for the cause).

## Mapping rules

- A mapping has one source tag and one target tag on two different connections.
- Scene inputs (sensors) can only be sources and scene outputs (actuators) only targets. A PLC tag can
  be either, if the driver reports it readable or writable.
- Each target has at most one source. A source can feed many targets.
- Chains (A → B → C) are fine; a loop is refused, and the refusal lists the loop.
- Factory I/O tags are referenced by address (`INPUT/FLOAT/0`), not by name. Renaming a tag in the
  scene keeps its mappings.
- The source is read by change-of-state subscription, plus a verification read once a second, when
  the driver supports it. Otherwise it is polled every `pollIntervalMs` (50 ms for PLCs, 17 ms, one
  frame, for the scene). Writes are coalesced per target: the latest value wins and nothing is lost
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
`limited`. Example, 0–10 V from Factory I/O to a Siemens analog value: scale `0 → 0, 10 → 27648`,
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
- Anyone who can log in can change what your PLCs receive. Factory I/O is a simulation, but the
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

**ToddySoft Connect drivers.** `./mvnw -pl toddysoft-simulation-bridge-dist -am package -Ptsc-drivers` builds
`toddysoft-simulation-bridge-<version>-tsc.zip`, which has ToddySoft Connect's S7, ADS, Modbus and OPC UA drivers
(version `tsc.version` in the root POM, at least 1.3.0) instead of PLC4X's. They use the same protocol
codes (`s7`, `ads`, `modbus-tcp`, `opcua`, …), so connection strings stay the same. The ToddySoft
Connect artifacts must be in your local Maven repository (they are not on Maven Central). They are
licensed under the ToddySoft Proprietary License and check their licence at run time; the zip's
`NOTICE` says so.

## Unattended start

**Windows with `factory-io-shm`.** The bridge must run in the same user session as Factory I/O, so
start it at logon, not as a Windows service:

```bat
schtasks /Create /TN "Factory IO bridge" /SC ONLOGON /IT /RL LIMITED ^
  /TR "\"C:\toddysoft-simulation-bridge\bin\toddysoft-simulation-bridge.cmd\" --data C:\toddysoft-simulation-bridge\data"
```

Use `/RL HIGHEST` instead of `/RL LIMITED` only if Factory I/O runs elevated (the elevation must
match).

**With `factory-io-web://localhost`, or on macOS and Linux,** a service works too (Windows service
wrapper, launchd, systemd), because the Web API does not depend on the session. Point `--data` at a
fixed directory.

The log goes to standard error, with timestamps; `conf/simplelogger.properties` sets levels and
format. It records connects and disconnects, failures (once per transition), configuration changes and
logins, never individual values or passwords. One PLC4X logger (`TagBatch`, the subscription emulation
of drivers like `simulated`) is set to errors only, because it warns on every overlapping poll tick.

## Limitations

- One Factory I/O scene per bridge. One user account.
- No substitute values when a connection fails: targets keep their last value, and the affected
  lines show `failing` until it is back. Factory I/O is a simulation, so there is no safe state to
  drive towards.
- Only what the PLC4X drivers offer: no arrays or structures on the scene side.
- Live values in the UI are refreshed four times a second. Latency is measured per line (last
  transfer time), not graphed.

## Building

```bash
./mvnw -pl toddysoft-simulation-bridge-dist -am verify
```

builds and tests the bridge and creates `toddysoft-simulation-bridge-dist/target/toddysoft-simulation-bridge-<version>.zip`.
The bridge module depends only on `plc4j-api` (the build fails if a driver or the PLC4X SPI shows up
outside test scope). Its tests use PLC4X's simulated driver, an in-memory test driver and the fake
Factory I/O of the Web API driver.

## Licence

Apache License, Version 2.0 ([LICENSE](LICENSE)). The distribution also bundles
`toddysoft-simulation-bridge-factoryio-engineio` (Ms-PL) and third-party libraries; its `NOTICE` lists them with their licences.
