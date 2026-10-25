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
# Factory I/O driver for PLC4X (Web API)

A PLC4X 1.0.0 driver (protocol code `factory-io-web`) that reads and writes the tags of a running
[Factory I/O](https://factoryio.com) scene through Factory I/O's built-in Web API. It works from any
operating system with Java 21 or later, on the Factory I/O machine or over the network, and needs
nothing from Factory I/O's SDK.

This is an unofficial driver; it is not affiliated with or endorsed by Real Games. It is written to
be donated to Apache PLC4X (Java 21, PLC4X 1.0.0 SPI, no dependency on other modules of this
repository).

## Enabling Factory I/O's web server

The Web API is part of Factory I/O Ultimate (the trial works too). Open the console in Factory I/O
(the `\` key) and enter:

```
app.web_server = True
```

The server listens on `app.web_server_url`, by default `http://*:7410` (all interfaces). If only
programs on the same machine need it, set `app.web_server_url = 'http://localhost:7410'` **before**
enabling the server: the Web API has no authentication (see [Security](#security)).

## Connection strings

| Connection string                                 | Meaning                                                    |
|---------------------------------------------------|------------------------------------------------------------|
| `factory-io-web://<host>[:<port>][?params]`       | HTTP (same as `factory-io-web:http://...`)                 |
| `factory-io-web:https://<host>[:<port>][?params]` | HTTPS, for a TLS-terminating proxy in front of Factory I/O |

The default port is 7410. Examples:

```
factory-io-web://localhost
factory-io-web://10.211.55.8?allow-insecure=true
factory-io-web:https://factory.example.com:8443?tls.trust-store=/etc/proxy-ca.p12&tls.trust-store-password=...
```

```java
try (PlcConnection connection = PlcDriverManager.getDefault().getConnectionFactory()
        .getConnection("factory-io-web://localhost")) {
    PlcReadResponse response = connection.readRequestBuilder()
        .addTagAddress("level", "name:Level meter")
        .build().execute().get();
    float level = response.getFloat("level");
}
```

## Parameters

| Parameter                  | Default | Meaning                                                                                      |
|----------------------------|---------|----------------------------------------------------------------------------------------------|
| `request-timeout-ms`       | 2000    | timeout of one HTTP request, connection set-up included                                      |
| `catalogue-refresh-ms`     | 1000    | how often the tag list is re-read before a request; `0` = only at connect                    |
| `polling-interval-ms`      | 17      | poll interval of change-of-state subscriptions (17 ms = one frame at full speed)             |
| `allow-insecure`           | false   | permit plain HTTP to a host other than this machine (warning on every connect)               |
| `tls.verify`               | true    | HTTPS: verify certificate and host name; `false` accepts anything (warning on every connect) |
| `tls.trust-store`          | –       | HTTPS: trust store with the proxy's certificate or CA (JVM default trust store otherwise)    |
| `tls.trust-store-password` | –       | its password (secret, never logged)                                                          |
| `tls.trust-store-type`     | PKCS12  | `PKCS12` or `JKS`                                                                            |

Unknown parameters are reported as warnings. The tag list is also re-read at once when Factory I/O
no longer knows a tag id (after a restart or a scene change), and the request is retried once.

## Addresses

| Address                     | Meaning                                                                     |
|-----------------------------|-----------------------------------------------------------------------------|
| `INPUT/FLOAT/0`             | input float 0 (in the Filling Tank scene: Level meter)                      |
| `output/bit/496`            | output bit 496 (direction and type are case-insensitive)                    |
| `name:Fill valve`           | the one tag named "Fill valve"                                              |
| `OUTPUT/name:Start`         | the output named "Start" (an input may have the same name)                  |
| `OUTPUT/BIT/0{mode: force}` | write mode, see [Forcing and fault injection](#forcing-and-fault-injection) |

- Directions `INPUT` (sensors) and `OUTPUT` (actuators); types `BIT` (PLC4X `BOOL`), `INT` (`DINT`,
  32-bit) and `FLOAT` (`REAL`, 32-bit). Addresses are Factory I/O's (Engine I/O) addresses: 0–511
  for bits, 0–255 for ints and floats.
- Names are compared case-sensitively, ignoring surrounding spaces. A name that several tags carry
  is ambiguous: the tag fails with `INVALID_ADDRESS`, listing the candidates; add a direction or use
  the address.
- Arrays and Memories are not supported (the Web API has none).
- The same addresses work with the shared-memory driver `factory-io-shm`.

## Response codes

| Situation                                                                           | Code               |
|-------------------------------------------------------------------------------------|--------------------|
| success                                                                             | `OK`               |
| address does not parse, ambiguous name                                              | `INVALID_ADDRESS`  |
| no such tag in the scene                                                            | `NOT_FOUND`        |
| writing an input (checked locally; Factory I/O's 406 maps here too)                 | `ACCESS_DENIED`    |
| wrong value type (e.g. text or a fraction for an int), non-finite float             | `INVALID_DATATYPE` |
| integer outside 32 bits, number too large for a float                               | `OUT_OF_RANGE`     |
| request timed out (`request-timeout-ms`)                                            | `REMOTE_BUSY`      |
| HTTP error, unreachable host, unexpected JSON, connection closed during the request | `REMOTE_ERROR`     |
| anything else                                                                       | `INTERNAL_ERROR`   |

Every tag of a request gets a code; request futures complete normally. Only connecting fails with
an exception (`PlcConnectionException`, naming the URL and the cause), and requests made after
`close()` fail.

## Security

Factory I/O's Web API has **no authentication** and **open CORS** (`Access-Control-Allow-Origin: *`):
anyone who can reach port 7410, and any web page opened in a browser on such a machine, can read and
change the scene's outputs. Factory I/O serves plain HTTP only.

The driver therefore:

- accepts plain HTTP only to loopback hosts (`localhost`, `127.0.0.0/8`, `::1`, or a name that
  resolves only to loopback addresses); any other host is refused with an explanation unless
  `allow-insecure=true` is set, and then every connect logs a warning;
- supports HTTPS (TLS 1.3 and 1.2 only, certificate and host name verified) for a TLS-terminating
  reverse proxy in front of Factory I/O; trust a private CA with `tls.trust-store`, or, for tests
  only, disable verification with `tls.verify=false` (warning on every connect);
- never sends credentials and rejects `PlcAuthentication`.

When remote access is not needed, configure Factory I/O to listen on `http://localhost:7410`.

## Threading and timing

- All connection methods are safe from any thread. Requests on one connection run one at a time on
  a platform thread owned by the connection.
- A read is one `GET /api/tag/values`; a write is one `PUT` per write mode used.
- Factory I/O exchanges its I/O once per rendered frame (about 17 ms at full speed, much longer
  when the simulation runs slowly). Polling faster than that only repeats values. A read took
  6.2 ms (median) over a local network, so polling every frame is possible.

## Subscriptions

Change-of-state and cyclic subscriptions are emulated by polling, with PLC4X's
`PollingSubscriptionConnectionBase`:

- change-of-state subscriptions poll every `polling-interval-ms` and report each change once;
  changes caused by the connection's own writes are reported too;
- cyclic subscriptions report the current values every interval;
- event subscriptions are not supported;
- events carry the new value only (PLC4X's `PlcSubscriptionEvent`);
- a tag that only fails (vanished, timeout) produces no event of its own; its error code travels
  with the next event caused by another tag of the same subscription. The driver logs a warning
  when a tag's result turns from OK to an error and an info message when it recovers;
- PLC4X runs one polling thread per polling interval; closing the connection stops them.

## Browsing

A browse query `*` returns every tag of the scene once, with its canonical address
(`INPUT/FLOAT/0`), whether it is readable and writable (outputs only), the supported subscription
types and the options `name`, `id`, `forced`, `forced-value`, `open-circuit` and `short-circuit`.
Queries can also be an address or a name with the wildcards `*` and `?` (`name:Start*`).

## Forcing and fault injection

Writes take an optional mode, `{mode: normal|force|release|always-on|always-off}` (quotes around the
word are accepted, as in other PLC4X tag options):

| Address                                               | Effect                                                                   | Web API endpoint                                |
|-------------------------------------------------------|--------------------------------------------------------------------------|-------------------------------------------------|
| `OUTPUT/BIT/0{mode: force}` with `true`               | forces the tag to the value                                              | `PUT /api/tag/values-force` `[{id, value}]`     |
| `name:Start light{mode: release}`                     | releases a force (not a fault); the value is ignored                     | `PUT /api/tag/values-release` `[id, ...]`       |
| `INPUT/BIT/1{mode: always-on}` with `true` / `false`  | fault injection: the bit reads always on (short circuit) / fault removed | `PUT /api/tag/values-alwayson` `[{id, value}]`  |
| `INPUT/BIT/1{mode: always-off}` with `true` / `false` | fault injection: the bit reads always off (open circuit) / fault removed | `PUT /api/tag/values-alwaysoff` `[{id, value}]` |

- Inputs can be forced and given faults (that is what fault injection is for), but not set with
  `normal`.
- `always-on` and `always-off` apply to bits only and take a boolean (`INVALID_DATATYPE` otherwise);
  `release` does not remove a fault, writing `false` with the same mode does.
- Forced values are checked like normal writes (`INVALID_DATATYPE`, `OUT_OF_RANGE`).
- A request with several modes sends one `PUT` per mode. Browsing shows `forced`, `forced-value`,
  `open-circuit` and `short-circuit`.
- A read ignores the mode.
- The shared-memory driver answers these modes with `UNSUPPORTED`.

Request shapes and effects as observed on Factory I/O on 2026-10-25 (the documentation does not
describe them). After a release, `forced-value` keeps the last forced value.
