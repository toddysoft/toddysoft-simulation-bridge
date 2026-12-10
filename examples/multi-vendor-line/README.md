# Multi-vendor production line

A small production line in the [Open Industry Project](https://github.com/Open-Industry-Project/Open-Industry-Project)
(OIP) whose three machines are controlled by PLCs of three makers, all meeting in the ToddySoft Simulation Bridge:

- **M1 Infeed & Inspection** on a Siemens **S7-1500**, over S7CommPlus (ToddySoft Connect `s7`);
- **M2 Sorter** on a Beckhoff **TwinCAT 3** IPC, over Secure ADS (`ads`);
- **M3 Packing & Outfeed** on a Schneider **M580**, over UMAS (`umas`);
- optionally, an office **KNX** light switch as the line's main switch, over KNXnet/IP (`knxnet-ip`).

The bridge connects the scene to the three PLCs, carries the hand-over signals from PLC to PLC, and switches the line
on in all three (always on, or with the KNX switch). OIP itself speaks none of these protocols. Every machine also reports production data (state,
counts, cycle time, speed, alarms, run time), so the line can later feed ToddySoft Studio or a time-series database.

```
 always on, or the KNX switch ──► LineOn (to all three PLCs)

 ┌──────── M1 Infeed & Inspection ────────┐ ┌──────── M2 Sorter ─────────┐ ┌──── M3 Packing & Outfeed ────┐
 │ S7-1500 (S7CommPlus)                   │ │ TwinCAT 3 (Secure ADS)     │ │ M580 (UMAS)                  │
 │ spawner → belt → colour sensor,        │ │ sorter belt, entry eye,    │ │ 3 lanes, each: eye, blade    │
 │ height check → reject diverter         │→│ 3 diverters → lanes 1..3   │→│ stop collects a batch of 4,  │
 │ → reject bin; exit eye                 │ │ (by colour)                │ │ released onto the outfeed →  │
 │ Start/Stop/Reset, stack light          │ │ buttons, stack light       │ │ shipping; buttons, light     │
 └────────────────────────────────────────┘ └────────────────────────────┘ └──────────────────────────────┘
```

Boxes come in three colours. M1 reads each box's colour, rejects boxes that are too tall or whose colour it did not
see, and hands good boxes to M2 one at a time, announcing each with one value, its token: a sequence number that counts
up, times four, plus the colour. M2 learns each box's colour from the token and pushes it into the lane of its colour; it waits when that lane is full.
M3 collects four boxes per lane behind a blade stop and releases them as a batch onto the outfeed.

The PLCs use no I/O: every simulated sensor and actuator is a plain variable of the PLC program, which the bridge
writes (sensors) and reads (actuators). Between the machines only levels and counters cross the bridge, so a missed
poll costs time, never a box.

## What is here

| Path | Content |
|---|---|
| `signals.csv` | every name of the line in one table: OIP tag, PLC symbol, kind, type, meaning; the tables below come from it |
| `oip/` | the OIP project: scene, the simulator program, 28 kept tests, the exported I/O list (`io-list.csv`) |
| `plc/oip-st/line.st` | the simulator program as one text: the reference the three PLC programs are translated from |
| `plc/s7-1500/` | M1 for TIA Portal V21 (SCL external sources), with its [README](plc/s7-1500/README.md) |
| `plc/twincat3/` | M2 for TwinCAT 3.1.4026 (`.TcGVL`/`.TcPOU`), with its [README](plc/twincat3/README.md) |
| `plc/m580/` | M3 for Control Expert V16.2 (`.xsy` variables, ST section), with its [README](plc/m580/README.md) |
| `bridge/config.template.json` | the bridge configuration: 4 connections, 65 mappings, placeholders for every site value |
| `bridge/make_config.py` | writes that template from `signals.csv` and the I/O list (`--knx`: with the switch); `--tables` prints the tables below |
| `tools/check_signals.py` | checks that a program declares every name of the table with its type, for each dialect |

The OIP project was built and tested with OIP from source at commit `0989c474` (2026-12-09). OIP's project format
may change between versions.

## 1. Run it in the simulator

No PLC needed: the simulator program runs all three machines in OIP's own controller, and a fourth program, `Link`,
stands in for the bridge (it copies each hand-over 100 ms late, as the bridge would).

1. Open `oip/` in OIP's desktop app.
2. **Simulation > Controller Properties...**: **Runs on: the simulator** (the project is saved that way).
3. Press **Play**. In the Tags panel set `Link.SwitchOn` true (the office switch), then press **Start** on the three
   machines' panels. Boxes flow, the lanes get only their colour, batches of four are shipped.

## 2. Run it on the real PLCs

In this mode OIP runs no program: the scene is driven by the three PLCs through the bridge.

1. **The PLC programs:** load each one as its README says:
   [S7-1500](plc/s7-1500/README.md), [TwinCAT 3](plc/twincat3/README.md), [M580](plc/m580/README.md). Each README
   also says what the PLC needs for the bridge (access level and TLS certificate, Secure ADS route and certificate,
   data dictionary and cybersecurity settings).
2. **OIP in bridge mode:** **Simulation > Controller Properties...**: **Runs on: an external PLC**, **The PLC polls the
   simulator**, port 5020 (tick **Reachable from the network** if the bridge runs on another machine). The scene's
   tags already have their I/O addresses; `oip/io-list.csv` is OIP's export of them.
3. **The bridge:** the distribution with ToddySoft Connect's drivers (`-tsc`), started with its data directory.
4. **The configuration:** copy `bridge/config.template.json` outside the repository and fill in the placeholders:

   | Placeholder | Replace with |
   |---|---|
   | `oip-sim.invalid` | the host OIP runs on (`localhost` on the same machine) |
   | `m1-s7.invalid`, `tls.pinned-fingerprints=CHANGE-ME` | the S7-1500's address and its certificate's SHA-256 fingerprint |
   | `m2-twincat.invalid`, `target-ams-net-id=CHANGE-ME` | the IPC's address and AMS Net ID |
   | `m3-m580.invalid` | the M580's address |
   | `ioList.path` (`CHANGE-ME/...`) | where `oip/io-list.csv` is on the bridge's machine (for **Re-import**) |

   Then **Import** it in the bridge (the bridge checks everything before it replaces anything).
5. **The secrets stay out of the configuration:** they go into `~/.toddysoft/connect/profiles.properties` on the
   bridge's machine (readable by its owner only), under the profiles the connection strings name: `m1-s7` (the
   S7-1500's password, see its README) and `m2-twincat` (the bridge's client certificate for Secure ADS, see the
   TwinCAT README). Register the Secure ADS route once, before the bridge connects.
6. Press **Play** in OIP, then **Start** on the three machines (M3, M2, M1). After a stop of the bridge or a PLC,
   press **Reset** first (see [When something stops](#when-something-stops)).

The template switches the line on without KNX: its three `*.lineon` mappings hold each PLC's `LineOn` true (the
expression `true`; their source, M1's colour sensor, is only there because a mapping needs one). To stop the whole
line, set the three expressions to `false`.

**With the KNX switch:** generate the configuration with `--knx`
(`bridge/make_config.py signals.csv oip/io-list.csv -o <your config> --knx`). It adds the connection `KNX` and takes
`LineOn` from the switch. Two more placeholders: `knx-gateway.invalid` (the KNX IP interface's address) and `0/0/1`
in `0/0/1:DPT1.001` (three mappings, the switch's group address). Pick the group address the switch sends **and a
device answers read requests for** (normally the light actuator's switching object, with its read flag set). The
bridge receives every telegram the switch sends, and in addition asks for the value once a second; if nobody
answers, the `KNX` mappings show a failing read every second, while presses still get through.

To switch back to the simulator, set **Runs on: the simulator** again; nothing else changes.

## Signals

What the bridge maps: sensors from OIP to the machine's PLC, actuators from the PLC to OIP (each actuator has exactly
one writer), hand-overs from PLC to PLC, and each PLC's `LineOn` (held true, or from the switch with `--knx`). "OIP tag / from" is the scene tag for
sensors and actuators, and the sending machine (or `KNX`) for inputs from elsewhere.

Each machine: `State` 0 stopped, 2 running, 3 starved (waiting for boxes), 4 blocked (waiting for the next machine), 9
faulted. `LineOn` and the machine's own **Start** (latched) let it run; **Stop** or `LineOn` off stops it; a fault
stops it until **Reset** (then **Start** again). Stack light: green running, amber waiting, red faulted.

M1 and M2 follow each box from sensor to sensor. A box taken off the belt by hand, or boxes pushed together behind a
jam, would put that tracking one box off for good, and every box after would land in a wrong lane. So **Reset stops a
machine and makes M1 and M2 forget the boxes they tracked**: boxes still on their belts are then rejected at M1 or run
off the end of the sorter (M2 `AlarmWord` bit 3), but never sorted into a wrong lane. M3 counts the boxes waiting in its
lanes; its Reset clears those counts too, except the Reset that clears a fault (so a bridge restart does not lose them):
press Reset once more to clear them as well, and empty its lanes first. To start clean: take the boxes off, press
**Reset** on all three, then **Start** M3, M2, M1.

### M1 Infeed & Inspection (S7-1500)

| Signal | Kind | Type | PLC symbol | OIP tag / from | Description |
|---|---|---|---|---|---|
| BeltRun | actuator | BOOL | `"SimIO".BeltRun` | `M1_BeltRun` | belt runs |
| BeltSpeedCmd | actuator | REAL | `"SimIO".BeltSpeedCmd` | `M1_BeltSpeedCmd` | belt speed set-point, m/s |
| SpawnRun | actuator | BOOL | `"SimIO".SpawnRun` | `M1_SpawnRun` | box feed runs |
| SpawnCount | sensor | DINT | `"SimIO".SpawnCount` | `M1_SpawnCount` | boxes fed so far |
| Colour | sensor | INT | `"SimIO".Colour` | `M1_Colour` | colour sensor: 0 none, 1 red, 2 green, 3 blue |
| HeightOk | sensor | BOOL | `"SimIO".HeightOk` | `M1_HeightOk` | height gate clear: nothing taller than 0.45 m in it |
| InspectEye | sensor | BOOL | `"SimIO".InspectEye` | `M1_InspectEye` | box in the height gate |
| Reject | actuator | BOOL | `"SimIO".Reject` | `M1_Reject` | reject diverter out |
| RejectEye | sensor | BOOL | `"SimIO".RejectEye` | `M1_RejectEye` | box in front of the reject diverter |
| RejectBinCount | sensor | INT | `"SimIO".RejectBinCount` | `M1_RejectBinCount` | boxes in the reject bin |
| ExitEye | sensor | BOOL | `"SimIO".ExitEye` | `M1_ExitEye` | box at the hand-over end |
| StartBtn | sensor | BOOL | `"SimIO".StartBtn` | `M1_StartBtn` | Start button |
| StopBtn | sensor | BOOL | `"SimIO".StopBtn` | `M1_StopBtn` | Stop button |
| ResetBtn | sensor | BOOL | `"SimIO".ResetBtn` | `M1_ResetBtn` | Reset button |
| Light | actuator | INT | `"SimIO".Light` | `M1_Light` | stack light: 1 green, 2 amber, 4 red |
| PartToken | handover | INT | `"Line".PartToken` |  | per good box handed to M2: sequence number * 4 + colour (sequence 1..8191, wraps to 1; colour 1 red, 2 green, 3 blue) |
| Heartbeat | handover | INT | `"Line".Heartbeat` |  | counts up every second |
| M2_ReadyToReceive | handover | BOOL | `"Line".M2_ReadyToReceive` | M2 | from M2: M2 can take the next box |
| M2_Heartbeat | handover | INT | `"Line".M2_Heartbeat` | M2 | from M2: counts up every second |
| LineOn | line | BOOL | `"Line".LineOn` | KNX | line switched on (office KNX switch) |
| State | data | INT | `"Line".State` |  | 0 stopped, 1 idle, 2 running, 3 starved, 4 blocked, 9 faulted |
| GoodCount | data | DINT | `"Line".GoodCount` |  | good boxes passed on (M1), sorted (M2), shipped (M3) |
| RejectCount | data | DINT | `"Line".RejectCount` |  | boxes rejected (M1), run off unsorted (M2); 0 on M3 |
| CycleTimeMs | data | DINT | `"Line".CycleTimeMs` |  | ms between the last two good boxes |
| BeltSpeed | data | REAL | `"Line".BeltSpeed` |  | commanded speed of the main belt, m/s |
| AlarmWord | data | INT | `"Line".AlarmWord` |  | bit 0 jam, 1 upstream heartbeat lost, 2 downstream heartbeat lost, 3 unannounced box (M2) |
| RunSeconds | data | DINT | `"Line".RunSeconds` |  | seconds in RUNNING since start-up |
| LastColour | data | INT | `"Line".LastColour` |  | colour of the last inspected box (0 none) |

### M2 Sorter (TwinCAT 3)

| Signal | Kind | Type | PLC symbol | OIP tag / from | Description |
|---|---|---|---|---|---|
| BeltRun | actuator | BOOL | `GVL_Sim.BeltRun` | `M2_BeltRun` | sorter belt runs |
| BeltSpeedCmd | actuator | REAL | `GVL_Sim.BeltSpeedCmd` | `M2_BeltSpeedCmd` | sorter belt speed set-point, m/s |
| EntryEye | sensor | BOOL | `GVL_Sim.EntryEye` | `M2_EntryEye` | box entering the sorter |
| Divert1 | actuator | BOOL | `GVL_Sim.Divert1` | `M2_Divert1` | diverter into lane 1 out |
| Divert2 | actuator | BOOL | `GVL_Sim.Divert2` | `M2_Divert2` | diverter into lane 2 out |
| Divert3 | actuator | BOOL | `GVL_Sim.Divert3` | `M2_Divert3` | diverter into lane 3 out |
| DivertEye1 | sensor | BOOL | `GVL_Sim.DivertEye1` | `M2_DivertEye1` | box in front of diverter 1 |
| DivertEye2 | sensor | BOOL | `GVL_Sim.DivertEye2` | `M2_DivertEye2` | box in front of diverter 2 |
| DivertEye3 | sensor | BOOL | `GVL_Sim.DivertEye3` | `M2_DivertEye3` | box in front of diverter 3 |
| OverflowCount | sensor | INT | `GVL_Sim.OverflowCount` | `M2_OverflowCount` | boxes run off the sorter's end (unknown colour) |
| StartBtn | sensor | BOOL | `GVL_Sim.StartBtn` | `M2_StartBtn` | Start button |
| StopBtn | sensor | BOOL | `GVL_Sim.StopBtn` | `M2_StopBtn` | Stop button |
| ResetBtn | sensor | BOOL | `GVL_Sim.ResetBtn` | `M2_ResetBtn` | Reset button |
| Light | actuator | INT | `GVL_Sim.Light` | `M2_Light` | stack light: 1 green, 2 amber, 4 red |
| M1_PartToken | handover | INT | `GVL_Line.M1_PartToken` | M1 | from M1: per good box: sequence number * 4 + colour (sequence 1..8191, wraps to 1; colour 1 red, 2 green, 3 blue) |
| M1_Heartbeat | handover | INT | `GVL_Line.M1_Heartbeat` | M1 | from M1: counts up every second |
| ReadyToReceive | handover | BOOL | `GVL_Line.ReadyToReceive` |  | M2 can take the next box |
| Heartbeat | handover | INT | `GVL_Line.Heartbeat` |  | counts up every second |
| M3_LaneReady1 | handover | BOOL | `GVL_Line.M3_LaneReady1` | M3 | from M3: lane 1 can take another box |
| M3_LaneReady2 | handover | BOOL | `GVL_Line.M3_LaneReady2` | M3 | from M3: lane 2 can take another box |
| M3_LaneReady3 | handover | BOOL | `GVL_Line.M3_LaneReady3` | M3 | from M3: lane 3 can take another box |
| M3_Heartbeat | handover | INT | `GVL_Line.M3_Heartbeat` | M3 | from M3: counts up every second |
| LineOn | line | BOOL | `GVL_Line.LineOn` | KNX | line switched on (office KNX switch) |
| State | data | INT | `GVL_Line.State` |  | 0 stopped, 1 idle, 2 running, 3 starved, 4 blocked, 9 faulted |
| GoodCount | data | DINT | `GVL_Line.GoodCount` |  | good boxes passed on (M1), sorted (M2), shipped (M3) |
| RejectCount | data | DINT | `GVL_Line.RejectCount` |  | boxes rejected (M1), run off unsorted (M2); 0 on M3 |
| CycleTimeMs | data | DINT | `GVL_Line.CycleTimeMs` |  | ms between the last two good boxes |
| BeltSpeed | data | REAL | `GVL_Line.BeltSpeed` |  | commanded speed of the main belt, m/s |
| AlarmWord | data | INT | `GVL_Line.AlarmWord` |  | bit 0 jam, 1 upstream heartbeat lost, 2 downstream heartbeat lost, 3 unannounced box (M2) |
| RunSeconds | data | DINT | `GVL_Line.RunSeconds` |  | seconds in RUNNING since start-up |
| Lane1Count | data | DINT | `GVL_Line.Lane1Count` |  | boxes sorted into lane 1 |
| Lane2Count | data | DINT | `GVL_Line.Lane2Count` |  | boxes sorted into lane 2 |
| Lane3Count | data | DINT | `GVL_Line.Lane3Count` |  | boxes sorted into lane 3 |

### M3 Packing & Outfeed (M580)

| Signal | Kind | Type | PLC symbol | OIP tag / from | Description |
|---|---|---|---|---|---|
| Lane1Run | actuator | BOOL | `Sim_Lane1Run` | `M3_Lane1Run` | lane 1 rollers run |
| Lane2Run | actuator | BOOL | `Sim_Lane2Run` | `M3_Lane2Run` | lane 2 rollers run |
| Lane3Run | actuator | BOOL | `Sim_Lane3Run` | `M3_Lane3Run` | lane 3 rollers run |
| Stop1 | actuator | BOOL | `Sim_Stop1` | `M3_Stop1` | lane 1 blade stop raised |
| Stop2 | actuator | BOOL | `Sim_Stop2` | `M3_Stop2` | lane 2 blade stop raised |
| Stop3 | actuator | BOOL | `Sim_Stop3` | `M3_Stop3` | lane 3 blade stop raised |
| LaneIn1 | sensor | BOOL | `Sim_LaneIn1` | `M3_LaneIn1` | box entering lane 1 |
| LaneIn2 | sensor | BOOL | `Sim_LaneIn2` | `M3_LaneIn2` | box entering lane 2 |
| LaneIn3 | sensor | BOOL | `Sim_LaneIn3` | `M3_LaneIn3` | box entering lane 3 |
| LaneOut1 | sensor | BOOL | `Sim_LaneOut1` | `M3_LaneOut1` | box leaving lane 1 past its stop |
| LaneOut2 | sensor | BOOL | `Sim_LaneOut2` | `M3_LaneOut2` | box leaving lane 2 past its stop |
| LaneOut3 | sensor | BOOL | `Sim_LaneOut3` | `M3_LaneOut3` | box leaving lane 3 past its stop |
| OutfeedRun | actuator | BOOL | `Sim_OutfeedRun` | `M3_OutfeedRun` | outfeed belt runs |
| OutfeedSpeedCmd | actuator | REAL | `Sim_OutfeedSpeedCmd` | `M3_OutfeedSpeedCmd` | outfeed belt speed set-point, m/s |
| OutfeedEndEye | sensor | BOOL | `Sim_OutfeedEndEye` | `M3_OutfeedEndEye` | box at the outfeed's end |
| ShipCount | sensor | INT | `Sim_ShipCount` | `M3_ShipCount` | boxes shipped |
| ShipRate | sensor | REAL | `Sim_ShipRate` | `M3_ShipRate` | boxes shipped per minute |
| ShipCycle | sensor | REAL | `Sim_ShipCycle` | `M3_ShipCycle` | average box lead time, s |
| OutfeedBlock | actuator | BOOL | `Sim_OutfeedBlock` | `M3_OutfeedBlock` | downstream refuses boxes (shipping blocked) |
| StartBtn | sensor | BOOL | `Sim_StartBtn` | `M3_StartBtn` | Start button |
| StopBtn | sensor | BOOL | `Sim_StopBtn` | `M3_StopBtn` | Stop button |
| ResetBtn | sensor | BOOL | `Sim_ResetBtn` | `M3_ResetBtn` | Reset button |
| Light | actuator | INT | `Sim_Light` | `M3_Light` | stack light: 1 green, 2 amber, 4 red |
| M2_Heartbeat | handover | INT | `Line_M2_Heartbeat` | M2 | from M2: counts up every second |
| LaneReady1 | handover | BOOL | `Line_LaneReady1` |  | lane 1 can take another box |
| LaneReady2 | handover | BOOL | `Line_LaneReady2` |  | lane 2 can take another box |
| LaneReady3 | handover | BOOL | `Line_LaneReady3` |  | lane 3 can take another box |
| Heartbeat | handover | INT | `Line_Heartbeat` |  | counts up every second |
| LineOn | line | BOOL | `Line_LineOn` | KNX | line switched on (office KNX switch) |
| State | data | INT | `Line_State` |  | 0 stopped, 1 idle, 2 running, 3 starved, 4 blocked, 9 faulted |
| GoodCount | data | DINT | `Line_GoodCount` |  | good boxes passed on (M1), sorted (M2), shipped (M3) |
| RejectCount | data | DINT | `Line_RejectCount` |  | boxes rejected (M1), run off unsorted (M2); 0 on M3 |
| CycleTimeMs | data | DINT | `Line_CycleTimeMs` |  | ms between the last two good boxes |
| BeltSpeed | data | REAL | `Line_BeltSpeed` |  | commanded speed of the main belt, m/s |
| AlarmWord | data | INT | `Line_AlarmWord` |  | bit 0 jam, 1 upstream heartbeat lost, 2 downstream heartbeat lost, 3 unannounced box (M2) |
| RunSeconds | data | DINT | `Line_RunSeconds` |  | seconds in RUNNING since start-up |
| Lane1Fill | data | INT | `Line_Lane1Fill` |  | boxes held in lane 1 |
| Lane2Fill | data | INT | `Line_Lane2Fill` |  | boxes held in lane 2 |
| Lane3Fill | data | INT | `Line_Lane3Fill` |  | boxes held in lane 3 |
| BatchesShipped | data | DINT | `Line_BatchesShipped` |  | batches of 4 released |

## Production data

Read by later data platforms, not mapped by the bridge. The same name means the same on every machine.

| Name | Type | Meaning | M1 symbol | M2 symbol | M3 symbol |
|---|---|---|---|---|---|
| State | INT | 0 stopped, 1 idle, 2 running, 3 starved, 4 blocked, 9 faulted | `"Line".State` | `GVL_Line.State` | `Line_State` |
| GoodCount | DINT | good boxes passed on (M1), sorted (M2), shipped (M3) | `"Line".GoodCount` | `GVL_Line.GoodCount` | `Line_GoodCount` |
| RejectCount | DINT | boxes rejected (M1), run off unsorted (M2); 0 on M3 | `"Line".RejectCount` | `GVL_Line.RejectCount` | `Line_RejectCount` |
| CycleTimeMs | DINT | ms between the last two good boxes | `"Line".CycleTimeMs` | `GVL_Line.CycleTimeMs` | `Line_CycleTimeMs` |
| BeltSpeed | REAL | commanded speed of the main belt, m/s | `"Line".BeltSpeed` | `GVL_Line.BeltSpeed` | `Line_BeltSpeed` |
| AlarmWord | INT | bit 0 jam, 1 upstream heartbeat lost, 2 downstream heartbeat lost, 3 unannounced box (M2) | `"Line".AlarmWord` | `GVL_Line.AlarmWord` | `Line_AlarmWord` |
| RunSeconds | DINT | seconds in RUNNING since start-up | `"Line".RunSeconds` | `GVL_Line.RunSeconds` | `Line_RunSeconds` |
| LastColour | INT | colour of the last inspected box (0 none) | `"Line".LastColour` | — | — |
| Lane1Count | DINT | boxes sorted into lane 1 | — | `GVL_Line.Lane1Count` | — |
| Lane2Count | DINT | boxes sorted into lane 2 | — | `GVL_Line.Lane2Count` | — |
| Lane3Count | DINT | boxes sorted into lane 3 | — | `GVL_Line.Lane3Count` | — |
| Lane1Fill | INT | boxes held in lane 1 | — | — | `Line_Lane1Fill` |
| Lane2Fill | INT | boxes held in lane 2 | — | — | `Line_Lane2Fill` |
| Lane3Fill | INT | boxes held in lane 3 | — | — | `Line_Lane3Fill` |
| BatchesShipped | DINT | batches of 4 released | — | — | `Line_BatchesShipped` |

`AlarmWord` bits: 0 jam (a box in front of an eye for 4 s while the belt runs; 10 s at M3's outfeed end, so a short
connection stall, during which the bridge holds M3's belts, does not look like a jam), 1 the upstream neighbour's heartbeat
stopped for 3 s, 2 the downstream neighbour's, 3 (M2) a box came that M1 never announced. A data platform reads these
values from the PLCs directly, with the same drivers; the bridge does not map them.

## When something stops

- **`LineOn` goes off** (the `*.lineon` expressions set to `false`, or the KNX switch turned off): every machine
  stops at once (actuators off, `State` 0) and starts again only with `LineOn` back on and its **Start** pressed. Boxes on the belts stay where they are and are tracked on.
- **The KNX connection drops** (with `--knx`): the PLCs keep the last `LineOn`; the line carries on as it was.
- **A PLC stops answering:** the bridge's watchdog switches that machine's actuators in the scene off; its neighbours
  see its heartbeat stop and fault after 3 s (`AlarmWord` bit 1 or 2), so the line stops instead of piling up boxes.
  When it answers again: **Reset**, then **Start** on the faulted machines.
- **The bridge restarts:** the PLCs keep `LineOn` and their counts. The heartbeats travel through the bridge, so a
  restart longer than 3 s faults all three machines; press **Reset** and **Start** on each when the bridge is back.

## Tests and checks

- **In the simulator:** the 28 kept tests (Tests overlay > Run Project Tests, or `npm run test-project -- <path to
  oip/> --jobs 1` in OIP's source checkout) cover each machine, the whole line, the hand-overs with a 300 ms delay,
  the switch turned off with boxes in transit, a lost neighbour, a missed colour, full lanes, a blocked outfeed and
  the production data. With OIP at the commit above, running the whole suite from the app's Tests overlay fails
  every second test (the app reuses the previous test's program, which then gets no inputs); each test passes on its
  own, and the command-line runner passes all 19.
- **The files** (from the repository root):

  ```
  python3 -m unittest discover examples/multi-vendor-line
  python3 examples/multi-vendor-line/tools/check_signals.py examples/multi-vendor-line/signals.csv \
          examples/multi-vendor-line/plc/s7-1500 --dialect s7      # likewise twincat3 twincat, m580 m580, oip-st oip
  ./mvnw -q -B -pl bridge test -Dtest=IoListParserTest             # the bridge reads the example's I/O list
  ```

- **After changing `signals.csv` or the scene:** export the I/O list again, run
  `bridge/make_config.py signals.csv oip/io-list.csv -o bridge/config.template.json`, and paste the output of
  `--tables` into this README.
