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
# Factory I/O probe

Checks, in one run, whether the two Factory I/O drivers see a running scene the same way:

1. **Connections**: opens `factory-io-web` (Web API) and, on Windows, `factory-io-shm` (shared memory)
   through PLC4X, and says why if one cannot connect.
2. **Tags**: browses both and lists every tag with address, name, direction, type and a status:
   `same`, `only web`, `only shm` or `differs (...)` (another name at the same address, or the same name
   at another address), followed by a count per status.
3. **Write test** (only with `--write-test`): writes a test value (bit inverted, int + 1, float + 1.0)
   through the Web API and checks it through shared memory, then the other way round, and restores
   the original value. Inputs are refused.
4. **Timing**: reads all tags in one request, and, with a write test tag, write-plus-read cycles over
   the Web API: median, 99th percentile and maximum.

Build it with `./mvnw verify`; the jar is `toddysoft-simulation-bridge-factoryio-probe/target/toddysoft-simulation-bridge-factoryio-probe.jar` and contains
everything (both drivers, PLC4X, engineio).

## Usage

```
java [--enable-native-access=ALL-UNNAMED] -jar toddysoft-simulation-bridge-factoryio-probe.jar [options]
```

| Option | Default | Meaning |
|--------|---------|---------|
| `--web <connection string>` | `factory-io-web://localhost` | Web API connection to compare |
| `--no-shm` | off | skip the shared-memory driver (automatic outside Windows) |
| `--write-test <address>` | none | output tag for the write test, e.g. `"name:Start light"`; without it nothing is written |
| `--timing <n>` | 50 | number of timed reads and write-plus-read cycles |
| `--help` | | the usage |

Exit codes: 0 the probe ran (even with differences), 1 an error stopped it (e.g. no driver could
connect), 2 usage error (including a write test on an input).

Factory I/O's web server must be enabled (`app.web_server = True` in Factory I/O's console) for the
Web API part; see the [Web API driver README](../toddysoft-simulation-bridge-factoryio-web-driver/README.md).

## On the Windows machine running Factory I/O (both drivers)

Load a scene, enable the web server, then:

```powershell
java --enable-native-access=ALL-UNNAMED -jar toddysoft-simulation-bridge-factoryio-probe.jar --write-test "name:Start light"
```

Expected: every tag `same`; the write test `ok` in both directions and `restored: ok`; timing on
localhost well below one frame (17 ms). Start the simulation first: Factory I/O takes outputs from
shared memory only while it runs, so with the scene stopped `shm -> web` reports `not observed`.
If `web: cannot connect` says connection refused on localhost, Factory I/O's web server is bound to
another address (`app.web_server_url`); use `http://*:7410` or pass `--web` with that address.

## From another machine (Web API only)

```
java -jar toddysoft-simulation-bridge-factoryio-probe.jar --no-shm --web "factory-io-web://10.211.55.8?allow-insecure=true"
```

`allow-insecure=true` is needed for plain HTTP to another host (the Web API has no authentication
and no encryption); without it the driver refuses to connect and says why.

## Logging

The probe prints its own report; the drivers' and PLC4X's warnings and errors are shown as well.
More detail: `java -Dorg.slf4j.simpleLogger.defaultLogLevel=debug -jar toddysoft-simulation-bridge-factoryio-probe.jar ...`.
