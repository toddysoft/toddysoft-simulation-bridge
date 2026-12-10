# M3 Packing & Outfeed on the M580 (Control Expert V16.2)

The program of machine M3, translated from `PROGRAM M3Packing` in [`../oip-st/line.st`](../oip-st/line.st). The
machine's sensors and actuators are unlocated variables, so no I/O module is involved: the bridge writes the
sensors from the OIP scene and reads the actuators back, over UMAS by symbol.

| File | Content |
|---|---|
| `variables.xsy` | every variable of the program, as Control Expert's variable export writes them: `Sim_*` (the simulated sensors and actuators), `Line_*` (hand-overs to and from M2, `Line_LineOn`, production data), `DownstreamStop` (operator: shipping refuses boxes), the set values (`JamTime`, `BatchSize`, `Speed`, with initial values), the timer and edge-detector instances (`TON`, `TOF`, `R_TRIG`, `F_TRIG`) and the working variables |
| `M3Packing.st` | the text of one ST section, four parts: inputs, states, outputs, data |

Control Expert sections have no local variables, so all of them are in the data editor; none is located (no `%M`,
`%MW` address), which UMAS's symbolic access does not need. The only change to the logic is one explicit
`INT_TO_DINT`, because Control Expert does not widen an `INT` to a `DINT` by itself.

## Load the program

1. Open the M580's project in Control Expert V16.2 (the program needs nothing else of it).
2. **Data Editor**: **File > Import...** (or right-click **Variables & FB instances > Import**), choose
   `variables.xsy`. The variables appear under **Elementary variables**, the timers and edge detectors under
   **Elementary FB instances**.
3. **Project Browser > Program > Tasks > MAST > Sections**: **New Section...**, name `M3Packing`, language **ST**.
   Open it and paste the content of `M3Packing.st`.
4. **Tools > Project Settings > General > PLC embedded data**: tick **Data dictionary** (UMAS finds the variables by
   name only with it).
5. **Build > Rebuild All Project**: no errors expected. Download and set the PLC to RUN.

**If `variables.xsy` is refused** (it was written without Control Expert at hand): create the variables by hand in
the Data Editor from the list in `variables.xsy` (each `<variables>` entry: name, type, comment, initial value). The
section text is unchanged.

## What the bridge needs from the PLC

- **Cybersecurity:** in the CPU's **Security** settings, the Modbus/UMAS service (port 502) must stay enabled, and
  if **Access control** is on, the bridge's machine must be in its list.
- **Run mode:** the program writes its outputs only in RUN; the bridge holds the scene's actuators off (watchdog)
  while the PLC does not answer.

## The connection in the bridge

```
umas:tcp://<m580-host>?unit-identifier=1
```

Port 502 is the default. Tags are the variable names, case-sensitive: `Sim_Lane1Run`, `Line_LaneReady1`. The
configuration template (`../../bridge/config.template.json`) has them all. `DownstreamStop` is not mapped: set it
from an operator screen (or Control Expert's animation table) to make shipping refuse boxes.
