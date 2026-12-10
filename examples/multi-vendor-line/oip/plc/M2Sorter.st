PROGRAM M2Sorter
(* M2 Sorter: takes the boxes M1 announces, pushes each into the lane of its colour; waits when that lane is full *)
VAR CONSTANT
  JamTime : TIME := T#4s;
  PushPulse : TIME := T#500ms;    (* the blade is out in 0.25 s and back in 0.25 s: it blocks the belt about 0.75 s *)
  MinAge : DINT := 15;             (* tenths of a second: an announcement younger than this cannot be the entering box *)
  Speed : REAL := 0.5;
  Capacity : INT := 6;             (* boxes announced or on the sorter before M2 stops taking more *)
END_VAR
VAR
  Init : BOOL;
  Started : BOOL;
  Run : BOOL;
  Faulted : BOOL;
  Waiting : BOOL;                  (* a box stands at its diverter and its lane is not ready *)
  WaitLane : INT;
  AlarmJam : BOOL;
  AlarmUp : BOOL;                  (* M1's heartbeat stopped *)
  AlarmDown : BOOL;                (* M3's heartbeat stopped *)
  AlarmUnannounced : BOOL;         (* a box came that M1 never announced (warning) *)
  StartEdge : R_TRIG;
  StopEdge : R_TRIG;
  ResetEdge : R_TRIG;
  EntryIn : R_TRIG;
  Div1In : R_TRIG;
  Div2In : R_TRIG;
  Div3In : R_TRIG;
  EntryF : TOF;                    (* eyes are debounced: a box must be gone 200 ms before the next one counts *)
  Div1F : TOF;
  Div2F : TOF;
  Div3F : TOF;
  Push1 : TOF;
  Push2 : TOF;
  Push3 : TOF;
  Clock : TON;                     (* runs freely for an hour, then restarts; the program counts its elapsed time *)
  ClockNow : DINT;                 (* tenths of a second on the clock *)
  ClockDone : DINT;                (* tenths of a second already counted *)
  Ticks : DINT;
  Tenths : INT;
  LastGoodTicks : DINT;
  HbUp : TON;
  HbDown : TON;
  LastHbUp : INT;
  LastHbDown : INT;
  JamEntry : TON;
  JamDiv : TON;
  LastToken : INT;                 (* the last token M1 sent *)
  LastOverflow : INT;
  Announced : ARRAY[1..8] OF INT;  (* colours M1 announced, of boxes not yet at the entry eye *)
  AnnTicks : ARRAY[1..8] OF DINT;  (* when each announcement arrived *)
  ACount : INT;
  BColour : ARRAY[1..8] OF INT;    (* boxes on the sorter, oldest first *)
  BZone : ARRAY[1..8] OF INT;      (* 0 before diverter 1, d after diverter d, 9 = gone *)
  BCount : INT;
  DivRise : ARRAY[1..3] OF BOOL;
  LaneReady : ARRAY[1..3] OF BOOL;
  PushNow : ARRAY[1..3] OF BOOL;
  c : INT;
  d : INT;
  j : INT;
  k : INT;
  n : INT;
END_VAR
  (* 1 inputs *)
  IF NOT Init THEN
    FOR j := 1 TO 8 DO Announced[j] := 0; BColour[j] := 0; BZone[j] := 0; END_FOR;
    LastToken := M2_in_M1_PartToken;
    LastOverflow := M2_OverflowCount;
    LastHbUp := M2_in_M1_Heartbeat;
    LastHbDown := M2_in_M3_Heartbeat;
    Init := TRUE;
  END_IF;
  StartEdge(CLK := M2_StartBtn);
  StopEdge(CLK := M2_StopBtn);
  ResetEdge(CLK := M2_ResetBtn);
  EntryF(IN := M2_EntryEye, PT := T#200ms);
  Div1F(IN := M2_DivertEye1, PT := T#200ms);
  Div2F(IN := M2_DivertEye2, PT := T#200ms);
  Div3F(IN := M2_DivertEye3, PT := T#200ms);
  EntryIn(CLK := EntryF.Q);
  Div1In(CLK := Div1F.Q);
  Div2In(CLK := Div2F.Q);
  Div3In(CLK := Div3F.Q);
  DivRise[1] := Div1In.Q;
  DivRise[2] := Div2In.Q;
  DivRise[3] := Div3In.Q;
  LaneReady[1] := M2_in_M3_LaneReady1;
  LaneReady[2] := M2_in_M3_LaneReady2;
  LaneReady[3] := M2_in_M3_LaneReady3;
  Clock(IN := NOT Clock.Q, PT := T#1h);   (* restarting it each tick would lose a scan per tick: here one per hour *)
  ClockNow := TIME_TO_DINT(Clock.ET) / 100;
  IF ClockNow < ClockDone THEN ClockDone := ClockDone - 36000; END_IF;   (* the clock restarted *)
  IF ClockDone < ClockNow THEN   (* one tenth per scan; a slow scan is caught up in the next ones *)
    ClockDone := ClockDone + 1;
    Ticks := Ticks + 1;
    Tenths := Tenths + 1;
    IF Tenths >= 10 THEN
      Tenths := 0;
      IF M2_out_Heartbeat >= 32767 THEN M2_out_Heartbeat := 0; ELSE M2_out_Heartbeat := M2_out_Heartbeat + 1; END_IF;
      IF M2_State = 2 THEN M2_RunSeconds := M2_RunSeconds + 1; END_IF;
    END_IF;
  END_IF;
  HbUp(IN := M2_in_M1_Heartbeat = LastHbUp, PT := T#3s);
  LastHbUp := M2_in_M1_Heartbeat;
  HbDown(IN := M2_in_M3_Heartbeat = LastHbDown, PT := T#3s);
  LastHbDown := M2_in_M3_Heartbeat;
  JamEntry(IN := M2_BeltRun AND M2_EntryEye, PT := JamTime);
  JamDiv(IN := M2_BeltRun AND (M2_DivertEye1 OR M2_DivertEye2 OR M2_DivertEye3), PT := JamTime);

  (* 2 states *)
  IF JamEntry.Q OR JamDiv.Q THEN AlarmJam := TRUE; END_IF;
  IF HbUp.Q THEN AlarmUp := TRUE; END_IF;
  IF HbDown.Q THEN AlarmDown := TRUE; END_IF;
  IF ResetEdge.Q THEN AlarmJam := FALSE; AlarmUp := FALSE; AlarmDown := FALSE; AlarmUnannounced := FALSE; END_IF;
  IF ResetEdge.Q THEN   (* Reset stops the machine and forgets the boxes it tracked; boxes left on the belt are rejected or run off, never sorted wrong *)
    ACount := 0; BCount := 0; Waiting := FALSE; WaitLane := 0;
    LastToken := M2_in_M1_PartToken;
  END_IF;
  Faulted := AlarmJam OR AlarmUp OR AlarmDown;
  IF StopEdge.Q OR ResetEdge.Q OR NOT LineOn THEN Started := FALSE; END_IF;   (* Reset also stops: Start runs the machine again *)
  IF Faulted THEN
    Started := FALSE;
  ELSIF StartEdge.Q AND LineOn THEN
    Started := TRUE;
  END_IF;
  Run := Started;

  (* tracking *)
  IF M2_in_M1_PartToken <> LastToken THEN
    LastToken := M2_in_M1_PartToken;
    IF ACount < 8 THEN
      ACount := ACount + 1;
      Announced[ACount] := M2_in_M1_PartToken MOD 4;   (* the token is sequence number * 4 + colour *)
      AnnTicks[ACount] := Ticks;
    END_IF;
  END_IF;
  IF EntryIn.Q THEN
    c := 0;   (* unknown: runs off the end *)
    IF ACount > 0 THEN   (* nested: ST evaluates every operand *)
      IF Ticks - AnnTicks[1] >= MinAge THEN   (* a box takes only an announcement old enough to be its own *)
        c := Announced[1];
        FOR j := 1 TO ACount - 1 DO Announced[j] := Announced[j + 1]; AnnTicks[j] := AnnTicks[j + 1]; END_FOR;
        ACount := ACount - 1;
      END_IF;
    END_IF;
    IF c = 0 THEN AlarmUnannounced := TRUE; END_IF;
    IF BCount < 8 THEN
      BCount := BCount + 1;
      BColour[BCount] := c;
      BZone[BCount] := 0;
    END_IF;
  END_IF;
  FOR d := 1 TO 3 DO
    IF DivRise[d] THEN
      k := 0;   (* the oldest box before diverter d is the one in front of it *)
      FOR j := BCount TO 1 BY -1 DO
        IF BZone[j] = d - 1 THEN k := j; END_IF;
      END_FOR;
      IF k > 0 THEN
        IF BColour[k] <> d THEN
          BZone[k] := d;
        ELSIF LaneReady[d] THEN
          PushNow[d] := TRUE;
          BZone[k] := 9;
        ELSE
          Waiting := TRUE;
          WaitLane := d;
        END_IF;
      END_IF;
    END_IF;
  END_FOR;
  IF Waiting THEN   (* nested: ST evaluates every operand, and WaitLane is 0 when nothing waits *)
    IF Run AND LaneReady[WaitLane] THEN
      k := 0;
      FOR j := BCount TO 1 BY -1 DO
        IF BZone[j] = WaitLane - 1 THEN k := j; END_IF;
      END_FOR;
      IF k > 0 THEN BZone[k] := 9; END_IF;
      PushNow[WaitLane] := TRUE;
      Waiting := FALSE;
    END_IF;
  END_IF;
  IF M2_OverflowCount <> LastOverflow THEN
    LastOverflow := M2_OverflowCount;
    k := 0;
    FOR j := BCount TO 1 BY -1 DO
      IF BZone[j] = 3 THEN k := j; END_IF;
    END_FOR;
    IF k > 0 THEN BZone[k] := 9; END_IF;
    M2_RejectCount := M2_RejectCount + 1;
  END_IF;
  n := 0;
  FOR j := 1 TO BCount DO
    IF BZone[j] <> 9 THEN
      n := n + 1;
      BColour[n] := BColour[j];
      BZone[n] := BZone[j];
    END_IF;
  END_FOR;
  BCount := n;
  IF PushNow[1] OR PushNow[2] OR PushNow[3] THEN
    IF PushNow[1] THEN M2_Lane1Count := M2_Lane1Count + 1; END_IF;
    IF PushNow[2] THEN M2_Lane2Count := M2_Lane2Count + 1; END_IF;
    IF PushNow[3] THEN M2_Lane3Count := M2_Lane3Count + 1; END_IF;
    M2_GoodCount := M2_Lane1Count + M2_Lane2Count + M2_Lane3Count;
    M2_CycleTimeMs := (Ticks - LastGoodTicks) * 100;
    LastGoodTicks := Ticks;
  END_IF;
  IF Faulted THEN M2_State := 9;
  ELSIF NOT Run THEN M2_State := 0;
  ELSIF Waiting THEN M2_State := 4;
  ELSIF BCount + ACount = 0 THEN M2_State := 3;
  ELSE M2_State := 2;
  END_IF;

  (* 3 outputs *)
  Push1(IN := PushNow[1], PT := PushPulse);
  Push2(IN := PushNow[2], PT := PushPulse);
  Push3(IN := PushNow[3], PT := PushPulse);
  PushNow[1] := FALSE;
  PushNow[2] := FALSE;
  PushNow[3] := FALSE;
  M2_Divert1 := Push1.Q;
  M2_Divert2 := Push2.Q;
  M2_Divert3 := Push3.Q;
  M2_BeltRun := Run AND NOT Waiting;
  M2_BeltSpeedCmd := Speed;
  M2_out_ReadyToReceive := Run AND NOT Waiting AND (BCount + ACount < Capacity);
  IF M2_State = 2 THEN M2_Light := 1; ELSIF M2_State = 9 THEN M2_Light := 4; ELSIF M2_State = 0 THEN M2_Light := 0; ELSE M2_Light := 2; END_IF;

  (* 4 data *)
  IF M2_BeltRun THEN M2_BeltSpeed := Speed; ELSE M2_BeltSpeed := 0.0; END_IF;
  M2_AlarmWord := 0;
  IF AlarmJam THEN M2_AlarmWord := M2_AlarmWord + 1; END_IF;
  IF AlarmUp THEN M2_AlarmWord := M2_AlarmWord + 2; END_IF;
  IF AlarmDown THEN M2_AlarmWord := M2_AlarmWord + 4; END_IF;
  IF AlarmUnannounced THEN M2_AlarmWord := M2_AlarmWord + 8; END_IF;
END_PROGRAM
