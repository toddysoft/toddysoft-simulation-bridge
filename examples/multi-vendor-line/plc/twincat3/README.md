# M2 Sorter on the TwinCAT 3 IPC (TwinCAT 3.1.4026)

The program of machine M2, translated from `PROGRAM M2Sorter` in [`../oip-st/line.st`](../oip-st/line.st). The
machine's sensors and actuators are plain global variables, so no I/O mapping is involved: the bridge writes the
sensors from the OIP scene and reads the actuators back, over Secure ADS with symbolic access.

| File | Object | Content |
|---|---|---|
| `GVL_Sim.TcGVL` | `GVL_Sim` (`qualified_only`) | the simulated sensors and actuators of M2 |
| `GVL_Line.TcGVL` | `GVL_Line` (`qualified_only`) | hand-overs to and from M1 and M3, `LineOn` (the office switch), production data |
| `M2Sorter.TcPOU` | `M2Sorter` (PROGRAM) | the machine's logic, four sections: inputs, states, outputs, data |

Nothing is persistent: after a restart the machine starts stopped with empty tracking queues.

## Load the program

1. In TwinCAT XAE Shell, open the IPC's solution (or create one with a standard PLC project) and select the IPC as
   target system.
2. In the PLC project: right-click **GVLs > Add > Existing Item...** and add `GVL_Sim.TcGVL` and `GVL_Line.TcGVL`;
   right-click **POUs > Add > Existing Item...** and add `M2Sorter.TcPOU`.
3. Call the program from the task: add the line `M2Sorter();` to `MAIN`, or add `M2Sorter` to `PlcTask`'s program
   calls instead of `MAIN`. The default `PlcTask` cycle (10 ms) is fine.
4. **Build > Build Solution**: no errors expected.
5. **Activate Configuration**, then **Login** and **Start** the PLC (port 851, the first PLC runtime).

## Secure ADS for the bridge

The bridge connects over Secure ADS (TLS, port 8016), which TwinCAT offers from 3.1.4024 on. Two things are set up
once, before the bridge connects; the exact steps are in ToddySoft Connect's ADS driver README (Secure ADS):

- **The bridge's client certificate:** a keystore with the certificate ToddySoft Connect presents (the driver can
  generate one). Its profile lives in `~/.toddysoft/connect/profiles.properties` on the bridge's machine, readable by
  its owner only (`chmod 600`), and the connection string names it with `auth-ref=m2-twincat`:

  ```
  m2-twincat.auth = certificate
  m2-twincat.keystore = <path to the keystore>
  m2-twincat.keystore-password = <its password>
  ```

- **The route on the IPC:** registered with ToddySoft Connect's `ads-route-tls` setup function (route name, and the
  IPC's user name and password, used once and not stored), or with TwinCAT's own route dialog with TLS. Without the
  route the connection fails with "unknown certificate" or "setup required".

**Or with a pre-shared key (TLS-PSK)** instead of a certificate: the IPC's `StaticRoutes.xml` gets a
`<Server><Tls><Psk>` entry with an identity and a password (TwinCAT then needs RUN > CONFIG > RUN), and the profile
carries the identity and the key TwinCAT derives from them, SHA-256 of identity and password written together
(`echo -n "<identity><password>" | shasum -a 256`):

```
m2-twincat.auth = pre-shared-key
m2-twincat.psk-identity = <identity>
m2-twincat.psk-key = <the 64 hex digits>
```

A PSK route has no setup function; create it on the IPC. If the bridge's machine also has a plain ADS route to the
IPC, give the secure connection its own source address with `tls-psk.local-address=<address>`: a Secure ADS session
from the plain route's address takes over that route on the IPC.

## The connection in the bridge

```
ads:tls://<ipc-host>?auth-ref=m2-twincat&target-ams-net-id=<AMS Net ID>&target-ams-port=851
ads:tls-psk://<ipc-host>:8016?auth-ref=m2-twincat&target-ams-port=851        (with a pre-shared key)
```

Over TLS-PSK the connection to the CX9240 worked without `target-ams-net-id`; add it if yours does not connect.

The AMS Net ID is on the IPC under **SYSTEM > General > AMS Net Id** in XAE (or the TwinCAT router's tray menu). Tags
are the qualified names: `GVL_Sim.BeltRun`, `GVL_Line.M1_PartToken`. The configuration template
(`../../bridge/config.template.json`) has them all.
