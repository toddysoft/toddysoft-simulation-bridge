PROGRAM M3Packing
(* M3 Packing & Outfeed: each lane collects 4 boxes behind its blade stop, then releases them as one batch onto
   the outfeed when the outfeed is empty *)
VAR_INPUT
  DownstreamStop : BOOL;           (* operator/test: shipping refuses boxes *)
END_VAR
VAR CONSTANT
  JamTime : TIME := T#10s;   (* longer than a bridge watchdog hold of a few seconds, which stops the outfeed while M3 believes it runs *)
  BatchSize : INT := 4;
  Speed : REAL := 0.6;             (* outfeed speed, m/s *)
END_VAR
VAR
  Init : BOOL;
  Started : BOOL;
  Run : BOOL;
  Faulted : BOOL;
  AlarmJam : BOOL;
  AlarmUp : BOOL;                  (* M2's heartbeat stopped *)
  StartEdge : R_TRIG;
  StopEdge : R_TRIG;
  ResetEdge : R_TRIG;
  In1 : R_TRIG;
  In2 : R_TRIG;
  In3 : R_TRIG;
  In1F : TOF;                      (* eyes are debounced: a box must be gone 200 ms before the next one counts *)
  In2F : TOF;
  In3F : TOF;
  OutF : TOF;
  OutFall : F_TRIG;                (* a box of the releasing lane has passed its out eye *)
  Clock : TON;                     (* runs freely for an hour, then restarts; the program counts its elapsed time *)
  ClockNow : DINT;                 (* tenths of a second on the clock *)
  ClockDone : DINT;                (* tenths of a second already counted *)
  Ticks : DINT;
  Tenths : INT;
  LastGoodTicks : DINT;
  HbUp : TON;
  LastHbUp : INT;
  OutfeedFull : TON;               (* a box stands at the outfeed's end: shipping takes nothing *)
  JamOutfeed : TON;
  LaneClear : TON;                 (* the releasing lane's out eye has been clear long enough: the batch is out *)
  InQuiet : TON;                   (* no box has entered the releasing lane for longer than one takes to slide through it *)
  Spacing : TON;                   (* time since the last batch left, so batches do not land on each other *)
  Fill : ARRAY[1..3] OF INT;
  Releasing : INT;                 (* lane releasing its batch, 0 = none *)
  LastShip : INT;
  Shipped : INT;
  LaneOut : BOOL;
  LaneIn : BOOL;                   (* the releasing lane's in eye, debounced *)
  Full : BOOL;
  Empty : BOOL;
  i : INT;
END_VAR
  (* 1 inputs *)
  IF NOT Init THEN
    FOR i := 1 TO 3 DO Fill[i] := 0; END_FOR;
    LastShip := M3_ShipCount;
    LastHbUp := M3_in_M2_Heartbeat;
    Init := TRUE;
  END_IF;
  StartEdge(CLK := M3_StartBtn);
  StopEdge(CLK := M3_StopBtn);
  ResetEdge(CLK := M3_ResetBtn);
  In1F(IN := M3_LaneIn1, PT := T#200ms);
  In2F(IN := M3_LaneIn2, PT := T#200ms);
  In3F(IN := M3_LaneIn3, PT := T#200ms);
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
      IF M3_out_Heartbeat >= 32767 THEN M3_out_Heartbeat := 0; ELSE M3_out_Heartbeat := M3_out_Heartbeat + 1; END_IF;
      IF M3_State = 2 THEN M3_RunSeconds := M3_RunSeconds + 1; END_IF;
    END_IF;
  END_IF;
  HbUp(IN := M3_in_M2_Heartbeat = LastHbUp, PT := T#3s);
  LastHbUp := M3_in_M2_Heartbeat;
  OutfeedFull(IN := M3_OutfeedEndEye, PT := T#2s);
  JamOutfeed(IN := M3_OutfeedRun AND M3_OutfeedEndEye AND NOT DownstreamStop, PT := JamTime);
  IF Releasing = 1 THEN LaneOut := M3_LaneOut1;
  ELSIF Releasing = 2 THEN LaneOut := M3_LaneOut2;
  ELSIF Releasing = 3 THEN LaneOut := M3_LaneOut3;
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
  IF StopEdge.Q OR ResetEdge.Q OR NOT LineOn THEN Started := FALSE; END_IF;   (* Reset also stops: Start runs the machine again *)
  IF Faulted THEN
    Started := FALSE;
  ELSIF StartEdge.Q AND LineOn THEN
    Started := TRUE;
  END_IF;
  Run := Started;

  (* tracking *)
  IF In1.Q THEN Fill[1] := Fill[1] + 1; END_IF;
  IF In2.Q THEN Fill[2] := Fill[2] + 1; END_IF;
  IF In3.Q THEN Fill[3] := Fill[3] + 1; END_IF;
  IF M3_ShipCount <> LastShip THEN
    Shipped := M3_ShipCount - LastShip;
    LastShip := M3_ShipCount;
    M3_GoodCount := M3_GoodCount + Shipped;
    M3_CycleTimeMs := (Ticks - LastGoodTicks) * 100;
    LastGoodTicks := Ticks;
  END_IF;
  IF Releasing > 0 THEN
    IF OutFall.Q AND Fill[Releasing] > 0 THEN Fill[Releasing] := Fill[Releasing] - 1; END_IF;
    IF Fill[Releasing] = 0 OR (LaneClear.Q AND InQuiet.Q) THEN   (* the timer covers boxes that left touching and were seen as one; a box pushed in late, while the lane was already releasing, still goes out with the batch *)
      Fill[Releasing] := 0;
      Releasing := 0;
      M3_BatchesShipped := M3_BatchesShipped + 1;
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
  IF Faulted THEN M3_State := 9;
  ELSIF NOT Run THEN M3_State := 0;
  ELSIF Releasing > 0 THEN M3_State := 2;
  ELSIF Full THEN M3_State := 4;
  ELSIF Empty THEN M3_State := 3;
  ELSE M3_State := 2;
  END_IF;

  (* 3 outputs *)
  M3_Lane1Run := Run;
  M3_Lane2Run := Run;
  M3_Lane3Run := Run;
  M3_Stop1 := Releasing <> 1;
  M3_Stop2 := Releasing <> 2;
  M3_Stop3 := Releasing <> 3;
  M3_OutfeedRun := Run AND NOT (DownstreamStop AND M3_OutfeedEndEye);   (* hold the first box at the end while shipping refuses *)
  M3_OutfeedSpeedCmd := Speed;
  M3_OutfeedBlock := DownstreamStop;
  M3_out_LaneReady1 := Run AND Fill[1] < BatchSize AND Releasing <> 1;
  M3_out_LaneReady2 := Run AND Fill[2] < BatchSize AND Releasing <> 2;
  M3_out_LaneReady3 := Run AND Fill[3] < BatchSize AND Releasing <> 3;
  IF M3_State = 2 THEN M3_Light := 1; ELSIF M3_State = 9 THEN M3_Light := 4; ELSIF M3_State = 0 THEN M3_Light := 0; ELSE M3_Light := 2; END_IF;

  (* 4 data *)
  IF M3_OutfeedRun THEN M3_BeltSpeed := Speed; ELSE M3_BeltSpeed := 0.0; END_IF;
  M3_Lane1Fill := Fill[1];
  M3_Lane2Fill := Fill[2];
  M3_Lane3Fill := Fill[3];
  M3_AlarmWord := 0;
  IF AlarmJam THEN M3_AlarmWord := M3_AlarmWord + 1; END_IF;
  IF AlarmUp THEN M3_AlarmWord := M3_AlarmWord + 2; END_IF;
END_PROGRAM
