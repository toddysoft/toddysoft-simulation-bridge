# M1 Infeed & Inspection on the S7-1500 (TIA Portal V21)

The program of machine M1, translated from `PROGRAM M1Inspection` in [`../oip-st/line.st`](../oip-st/line.st). The
machine's sensors and actuators are plain members of a global data block, so no I/O module is involved: the bridge
writes the sensors from the OIP scene and reads the actuators back, over S7CommPlus with symbolic access.

| File | Block | Content |
|---|---|---|
| `SimIO.db` | `"SimIO"` (global DB) | the simulated sensors and actuators of M1 |
| `Line.db` | `"Line"` (global DB) | hand-overs to and from M2, `LineOn` (the office switch), production data |
| `M1Inspection.scl` | `"M1Inspection"` (FB), `"M1InspectionDB"` (its instance DB) | the machine's logic, four sections: inputs, states, outputs, data |

All data blocks are optimized and non-retain: after a restart the machine starts stopped with empty tracking queues.

## Load the program

1. Create a project with your CPU (or open the one of this PLC; the program needs nothing else of it).
2. In the project tree, under the CPU: **External source files > Add new external file**, add the three files.
3. Right-click each file and **Generate blocks from source**, in this order: `SimIO.db`, `Line.db`,
   `M1Inspection.scl`.
4. Call the FB from the CPU's existing `Main [OB1]`: in SCL add the line `"M1InspectionDB"();`, or in LAD/FBD drag
   `M1Inspection` into a network (TIA Portal then asks for an instance DB; any name will do, and the unused
   `"M1InspectionDB"` can be deleted). The bridge reads only `"SimIO"` and `"Line"`.
5. **Compile > Software (rebuild all)**: no errors, no warnings expected.
6. Check in `"SimIO"` and `"Line"` (open the DB) that the columns **Accessible from HMI/OPC UA/Web API** and
   **Writable from HMI/OPC UA/Web API** are ticked for every member (TIA Portal's default). The bridge needs both.
7. Download to the CPU and set it to RUN.

## What the bridge needs from the CPU

- **Access level:** CPU properties > **Protection & Security > Access level**: "Full access (no protection)" or, as
  recommended, a lower level with a password. ToddySoft Connect logs in with that password (legitimation). PUT/GET
  communication is **not** needed: S7CommPlus reads optimized blocks symbolically.
- **Secure communication (TLS):** CPU properties > **Protection & Security > Connection mechanisms / Certificate
  manager**: give the CPU a PLC communication certificate (TIA Portal V17+ creates a self-signed one when you enable
  secure PG/HMI communication). The bridge connects with `min-protocol=v3-tls` and pins the certificate's SHA-256
  fingerprint instead of checking its host name.
- **The certificate's fingerprint:** export the PLC communication certificate from the certificate manager (`.cer`),
  then on the bridge's machine:

  ```
  openssl x509 -in plc.cer -inform der -noout -fingerprint -sha256
  ```

  The value after `SHA256 Fingerprint=` (colon-separated hex) goes into `tls.pinned-fingerprints=` of the `M1_S7`
  connection string, in place of `CHANGE-ME`.

## The password on the bridge's machine

The password never goes into the connection string (ToddySoft Connect refuses `password=` there). The connection
string names a profile, `auth-ref=m1-s7`, and the profile lives in `~/.toddysoft/connect/profiles.properties` on the
machine the bridge runs on, readable by its owner only (`chmod 600`):

```
m1-s7.auth = s7commplus-legitimation
m1-s7.password = <the access-level password>
```

Add `m1-s7.username = <user>` if the CPU uses user management (TIA Portal V19+) instead of a single access-level
password. The `auth` value must be `s7commplus-legitimation`: a profile with `auth = username-password` is refused
("Driver 's7' does not accept 'username-password' credentials").

**The fingerprint without TIA Portal:** connect once with `tls.verify=false` in place of `tls.pinned-fingerprints=`.
The driver logs the CPU certificate's SHA-256 and the exact `tls.pinned-fingerprints=...` to use. Only do this on a
network you trust, and switch to the pin right after.

## The connection in the bridge

```
s7://<cpu-host>?auth-ref=m1-s7&min-protocol=v3-tls&tls.pinned-fingerprints=<SHA-256 fingerprint>&poll-interval-ms=50
```

`poll-interval-ms=50` matters: the S7 driver follows the PLC's values by polling them, every 1000 ms by
default. The scene would then see M1's outputs (belt, reject diverter) up to a second late, and a
pulse shorter than the interval not at all. At 50 ms the outputs arrive within about a twentieth of a
second.

Tags are the members, with the block name in quotes: `"SimIO".BeltRun`, `"Line".PartToken`. The configuration template
(`../../bridge/config.template.json`) has them all.
