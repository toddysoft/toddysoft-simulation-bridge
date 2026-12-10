(* M3 Packing & Outfeed on the M580: the text of one ST section in the MAST task (Control Expert V16.2).
   Translated from PROGRAM M3Packing in plc/oip-st/line.st, section by section (same states, constants, order).
   Control Expert sections have no local variables: every variable used here, the timers and edge detectors
   included, is an unlocated variable of variables.xsy. Sim_* are the simulated sensors and actuators, Line_* the
   hand-overs, LineOn and production data; the bridge reads and writes both over UMAS. *)
(* 1 inputs *)
IF NOT Init THEN
  FOR i := 1 TO 3 DO Fill[i] := 0; END_FOR;
  LastShip := Sim_ShipCount;
  LastHbUp := Line_M2_Heartbeat;
  Init := TRUE;
END_IF;
StartEdge(CLK := Sim_StartBtn);
StopEdge(CLK := Sim_StopBtn);
ResetEdge(CLK := Sim_ResetBtn);
In1F(IN := Sim_LaneIn1, PT := T#200ms);
In2F(IN := Sim_LaneIn2, PT := T#200ms);
In3F(IN := Sim_LaneIn3, PT := T#200ms);
In1(CLK := In1F.Q);
In2(CLK := In2F.Q);
In3(CLK := In3F.Q);
Clock(IN := NOT Clock.Q, PT := T#1h);   (* restarting it each tick would lose a scan per tick: here one per hour *)
ClockNow := TIME_TO_DINT(Clock.ET) / 100;
IF ClockNow < ClockDone THEN ClockDone := ClockDone - 36000; END_IF;   (* the clock restarted *)
IF ClockDone < ClockNow THEN   (* one tenth per scan; a slow scan is caught up in the next ones *)
  ClockDone := ClockDone + 1;
  Ticks := Ticks + 1;
  Tenths := Tenths + 1;
  IF Tenths >= 10 THEN
    Tenths := 0;
    IF Line_Heartbeat >= 32767 THEN Line_Heartbeat := 0; ELSE Line_Heartbeat := Line_Heartbeat + 1; END_IF;
    IF Line_State = 2 THEN Line_RunSeconds := Line_RunSeconds + 1; END_IF;
  END_IF;
END_IF;
HbUp(IN := Line_M2_Heartbeat = LastHbUp, PT := T#3s);
LastHbUp := Line_M2_Heartbeat;
OutfeedFull(IN := Sim_OutfeedEndEye, PT := T#2s);
JamOutfeed(IN := Sim_OutfeedRun AND Sim_OutfeedEndEye AND NOT DownstreamStop, PT := JamTime);
IF Releasing = 1 THEN LaneOut := Sim_LaneOut1;
ELSIF Releasing = 2 THEN LaneOut := Sim_LaneOut2;
ELSIF Releasing = 3 THEN LaneOut := Sim_LaneOut3;
ELSE LaneOut := FALSE;
END_IF;
IF Releasing = 1 THEN LaneIn := In1F.Q;
ELSIF Releasing = 2 THEN LaneIn := In2F.Q;
ELSIF Releasing = 3 THEN LaneIn := In3F.Q;
ELSE LaneIn := FALSE;
END_IF;
OutF(IN := LaneOut, PT := T#200ms);
OutFall(CLK := OutF.Q);
LaneClear(IN := Releasing > 0 AND NOT OutF.Q, PT := T#3s);
InQuiet(IN := Releasing > 0 AND NOT LaneIn, PT := T#12s);   (* a box takes about 9 s from the in eye to the out eye *)

(* 2 states *)
IF JamOutfeed.Q THEN AlarmJam := TRUE; END_IF;
IF HbUp.Q THEN AlarmUp := TRUE; END_IF;
IF ResetEdge.Q THEN AlarmJam := FALSE; AlarmUp := FALSE; END_IF;
IF ResetEdge.Q AND NOT Faulted THEN   (* Reset stops the machine and forgets the boxes it counted, but not the Reset that clears a fault: clear the lanes first *)
  FOR i := 1 TO 3 DO Fill[i] := 0; END_FOR;
  Releasing := 0;
END_IF;
Faulted := AlarmJam OR AlarmUp;
IF StopEdge.Q OR ResetEdge.Q OR NOT Line_LineOn THEN Started := FALSE; END_IF;   (* Reset also stops: Start runs the machine again *)
IF Faulted THEN
  Started := FALSE;
ELSIF StartEdge.Q AND Line_LineOn THEN
  Started := TRUE;
END_IF;
Run := Started;

(* tracking *)
IF In1.Q THEN Fill[1] := Fill[1] + 1; END_IF;
IF In2.Q THEN Fill[2] := Fill[2] + 1; END_IF;
IF In3.Q THEN Fill[3] := Fill[3] + 1; END_IF;
IF Sim_ShipCount <> LastShip THEN
  Shipped := Sim_ShipCount - LastShip;
  LastShip := Sim_ShipCount;
  Line_GoodCount := Line_GoodCount + INT_TO_DINT(Shipped);   (* Control Expert does not widen INT to DINT by itself *)
  Line_CycleTimeMs := (Ticks - LastGoodTicks) * 100;
  LastGoodTicks := Ticks;
END_IF;
IF Releasing > 0 THEN
  IF OutFall.Q AND Fill[Releasing] > 0 THEN Fill[Releasing] := Fill[Releasing] - 1; END_IF;
  IF Fill[Releasing] = 0 OR (LaneClear.Q AND InQuiet.Q) THEN   (* the timer covers boxes that left touching and were seen as one; a box pushed in late, while the lane was already releasing, still goes out with the batch *)
    Fill[Releasing] := 0;
    Releasing := 0;
    Line_BatchesShipped := Line_BatchesShipped + 1;
  END_IF;
END_IF;
Spacing(IN := Releasing = 0, PT := T#4s);
IF Releasing = 0 AND Run AND Spacing.Q AND NOT OutfeedFull.Q THEN
  FOR i := 3 TO 1 BY -1 DO
    IF Fill[i] >= BatchSize THEN Releasing := i; END_IF;
  END_FOR;
END_IF;
Full := FALSE;
Empty := TRUE;
FOR i := 1 TO 3 DO
  IF Fill[i] >= BatchSize THEN Full := TRUE; END_IF;
  IF Fill[i] > 0 THEN Empty := FALSE; END_IF;
END_FOR;
IF Faulted THEN Line_State := 9;
ELSIF NOT Run THEN Line_State := 0;
ELSIF Releasing > 0 THEN Line_State := 2;
ELSIF Full THEN Line_State := 4;
ELSIF Empty THEN Line_State := 3;
ELSE Line_State := 2;
END_IF;

(* 3 outputs *)
Sim_Lane1Run := Run;
Sim_Lane2Run := Run;
Sim_Lane3Run := Run;
Sim_Stop1 := Releasing <> 1;
Sim_Stop2 := Releasing <> 2;
Sim_Stop3 := Releasing <> 3;
Sim_OutfeedRun := Run AND NOT (DownstreamStop AND Sim_OutfeedEndEye);   (* hold the first box at the end while shipping refuses *)
Sim_OutfeedSpeedCmd := Speed;
Sim_OutfeedBlock := DownstreamStop;
Line_LaneReady1 := Run AND Fill[1] < BatchSize AND Releasing <> 1;
Line_LaneReady2 := Run AND Fill[2] < BatchSize AND Releasing <> 2;
Line_LaneReady3 := Run AND Fill[3] < BatchSize AND Releasing <> 3;
IF Line_State = 2 THEN Sim_Light := 1; ELSIF Line_State = 9 THEN Sim_Light := 4; ELSIF Line_State = 0 THEN Sim_Light := 0; ELSE Sim_Light := 2; END_IF;

(* 4 data *)
IF Sim_OutfeedRun THEN Line_BeltSpeed := Speed; ELSE Line_BeltSpeed := 0.0; END_IF;
Line_Lane1Fill := Fill[1];
Line_Lane2Fill := Fill[2];
Line_Lane3Fill := Fill[3];
Line_AlarmWord := 0;
IF AlarmJam THEN Line_AlarmWord := Line_AlarmWord + 1; END_IF;
IF AlarmUp THEN Line_AlarmWord := Line_AlarmWord + 2; END_IF;
