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
# Factory I/O driver for PLC4X (shared memory)

A PLC4X 1.0.0 driver (protocol code `factory-io-shm`) that reads and writes the tags of a running
Factory I/O scene through Engine I/O's shared memory, using this repository's `toddysoft-simulation-bridge-factoryio-engineio` library
(Ms-PL, used as a binary dependency). It is the fastest way to reach Factory I/O (about 30 µs per
synchronization) and needs no configuration in Factory I/O, but only works **on the Windows machine
running Factory I/O, in the same user session**.

Addresses, response codes and subscriptions are the same as for the Web API driver
[`factory-io-web`](../toddysoft-simulation-bridge-factoryio-web-driver/README.md), so switching between them means changing only
the connection string. There is no fallback from one to the other.

This is an unofficial driver; it is not affiliated with or endorsed by Real Games.

## Connection string

```
factory-io-shm://localhost[?params]
```

`localhost` is there because PLC4X's driver manager parses connection strings as URIs, which need a
host; any other host is refused with a hint to use `factory-io-web://<host>`. On an operating system
other than Windows, connecting fails with the same hint.

```java
try (PlcConnection connection = PlcDriverManager.getDefault().getConnectionFactory()
        .getConnection("factory-io-shm://localhost")) {
    connection.writeRequestBuilder().addTagAddress("fill", "name:Fill valve", 5.0f).build().execute().get();
}
```

The JVM needs native access for engineio: `--enable-native-access=ALL-UNNAMED` on the class path
(or `Enable-Native-Access: ALL-UNNAMED` in an executable jar's manifest).

## Parameters

| Parameter | Default | Meaning |
|-----------|---------|---------|
| `lock-timeout-ms` | 1000 | how long one synchronization waits for the Engine I/O mutex |
| `polling-interval-ms` | 17 | poll interval of change-of-state subscriptions (17 ms = one frame at full speed) |

## Addresses and response codes

As for [`factory-io-web`](../toddysoft-simulation-bridge-factoryio-web-driver/README.md#addresses): `INPUT/FLOAT/0`,
`name:Fill valve`, `OUTPUT/name:Start`. Tags are the **named** points of the input and output
groups of type bit, int and float; unnamed addresses are `NOT_FOUND`, as they are for the Web API.
The Engine I/O types the Web API lacks (byte, short, long, double, string, date/time, time span) and
the Memory group are not offered; use `toddysoft-simulation-bridge-factoryio-engineio` directly for those.

Differences to the Web API driver:

| Situation | Code |
|-----------|------|
| write mode `force`, `release`, `always-on`, `always-off` (Web API only) | `UNSUPPORTED` |
| mutex not acquired within `lock-timeout-ms` | `REMOTE_BUSY`; usually nothing was written, but if the timeout hit after the points were set, engineio writes them with the next synchronization |
| mutex abandoned by a crashed program | treated as acquired (`OK`), logged as a warning |

## Things to know

- **No scene, no tags**: opening the shared memory always succeeds on Windows, even without Factory
  I/O (it is created if needed). Without a loaded scene there are no names, so every address is
  `NOT_FOUND` and browsing returns nothing.
- **Windows services** run in another session and cannot see Factory I/O's shared memory; they see
  an empty scene. Use `factory-io-web://localhost` from a service.
- **Stale shared memory**: if Factory I/O exits while another Engine I/O program keeps the mapping
  open, the old names stay and look like a loaded scene; shared memory has no liveness signal.
- **Polling rate**: Factory I/O exchanges its I/O once per rendered frame (about 17 ms at full
  speed). Polling much faster only repeats values, and every synchronization holds the mutex
  Factory I/O needs: at 10 kHz the mutex was held 31 % of the time (measured).
- **Outputs take effect while the simulation runs**: Factory I/O picks up outputs written to shared
  memory only while the scene runs (observed); with the simulation stopped a write lands in shared
  memory but Factory I/O, and so the Web API, does not see it. Web API writes are applied even when
  stopped.
- **Writes synchronize twice**: engineio (like Engine I/O itself) ignores setting a value equal to
  the one it has cached, so a write first synchronizes to see values other programs wrote meanwhile,
  then sets the points and synchronizes again.
- **Threading**: all methods are safe from any thread; requests on one connection run one at a time
  on a platform thread owned by the connection. Each connection has its own `MemoryMap`; several
  connections in one JVM work independently.

## Subscriptions and browsing

As for the Web API driver (polling with PLC4X's `PollingSubscriptionConnectionBase`; change-of-state
and cyclic). Browse items carry the option `name` only (shared memory has no forced or fault state).
