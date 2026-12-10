(* Multi-vendor line: three machines (M1 inspection, M2 sorter, M3 packing) and Link, which carries the
   hand-over signals between them with a delay, standing in for the ToddySoft Simulation Bridge. *)
VAR_GLOBAL
  (* scene: sensors and actuators of all three machines *)
  (* hand-over: each machine's own values (_out_) and what Link delivered to its neighbours (_in_) *)
  M1_out_PartToken : INT;
  M2_in_M1_PartToken : INT;
  M1_out_Heartbeat : INT;
  M2_in_M1_Heartbeat : INT;
  M2_out_ReadyToReceive : BOOL;
  M1_in_M2_ReadyToReceive : BOOL;
  M2_out_Heartbeat : INT;
  M1_in_M2_Heartbeat : INT;
  M3_in_M2_Heartbeat : INT;
  M3_out_LaneReady1 : BOOL;
  M2_in_M3_LaneReady1 : BOOL;
  M3_out_LaneReady2 : BOOL;
  M2_in_M3_LaneReady2 : BOOL;
  M3_out_LaneReady3 : BOOL;
  M2_in_M3_LaneReady3 : BOOL;
  M3_out_Heartbeat : INT;
  M2_in_M3_Heartbeat : INT;
  (* production data *)
  M1_State : INT;
  M1_GoodCount : DINT;
  M1_RejectCount : DINT;
  M1_CycleTimeMs : DINT;
  M1_BeltSpeed : REAL;
  M1_AlarmWord : INT;
  M1_RunSeconds : DINT;
  M1_LastColour : INT;
  M2_State : INT;
  M2_GoodCount : DINT;
  M2_RejectCount : DINT;
  M2_CycleTimeMs : DINT;
  M2_BeltSpeed : REAL;
  M2_AlarmWord : INT;
  M2_RunSeconds : DINT;
  M2_Lane1Count : DINT;
  M2_Lane2Count : DINT;
  M2_Lane3Count : DINT;
  M3_State : INT;
  M3_GoodCount : DINT;
  M3_RejectCount : DINT;
  M3_CycleTimeMs : DINT;
  M3_BeltSpeed : REAL;
  M3_AlarmWord : INT;
  M3_RunSeconds : DINT;
  M3_Lane1Fill : INT;
  M3_Lane2Fill : INT;
  M3_Lane3Fill : INT;
  M3_BatchesShipped : DINT;
  LineOn : BOOL;            (* the office KNX switch, delivered by Link *)
END_VAR

VAR_GLOBAL
  M1_BeltRun AT %QX0.0 : BOOL;
  M1_BeltSpeedCmd AT %QD50 : REAL;
  M1_SpawnRun AT %QX0.1 : BOOL;
  M1_SpawnCount AT %ID50 : DINT;
  M1_Colour AT %IW0 : INT;
  M1_HeightOk AT %IX0.0 : BOOL;
  M1_InspectEye AT %IX0.1 : BOOL;
  M1_Reject AT %QX0.2 : BOOL;
  M1_RejectEye AT %IX0.2 : BOOL;
  M1_RejectBinCount AT %IW1 : INT;
  M1_ExitEye AT %IX0.3 : BOOL;
  M1_StartBtn AT %IX0.4 : BOOL;
  M1_StopBtn AT %IX0.5 : BOOL;
  M1_ResetBtn AT %IX0.6 : BOOL;
  M1_Light AT %QW0 : INT;
  M2_BeltRun AT %QX0.3 : BOOL;
  M2_BeltSpeedCmd AT %QD51 : REAL;
  M2_EntryEye AT %IX0.7 : BOOL;
  M2_Divert1 AT %QX0.4 : BOOL;
  M2_Divert2 AT %QX0.5 : BOOL;
  M2_Divert3 AT %QX0.6 : BOOL;
  M2_DivertEye1 AT %IX1.0 : BOOL;
  M2_DivertEye2 AT %IX1.1 : BOOL;
  M2_DivertEye3 AT %IX1.2 : BOOL;
  M2_OverflowCount AT %IW2 : INT;
  M2_StartBtn AT %IX1.3 : BOOL;
  M2_StopBtn AT %IX1.4 : BOOL;
  M2_ResetBtn AT %IX1.5 : BOOL;
  M2_Light AT %QW1 : INT;
  M3_Lane1Run AT %QX0.7 : BOOL;
  M3_Lane2Run AT %QX1.0 : BOOL;
  M3_Lane3Run AT %QX1.1 : BOOL;
  M3_Stop1 AT %QX1.2 : BOOL;
  M3_Stop2 AT %QX1.3 : BOOL;
  M3_Stop3 AT %QX1.4 : BOOL;
  M3_LaneIn1 AT %IX1.6 : BOOL;
  M3_LaneIn2 AT %IX1.7 : BOOL;
  M3_LaneIn3 AT %IX2.0 : BOOL;
  M3_LaneOut1 AT %IX2.1 : BOOL;
  M3_LaneOut2 AT %IX2.2 : BOOL;
  M3_LaneOut3 AT %IX2.3 : BOOL;
  M3_OutfeedRun AT %QX1.5 : BOOL;
  M3_OutfeedSpeedCmd AT %QD52 : REAL;
  M3_OutfeedEndEye AT %IX2.4 : BOOL;
  M3_ShipCount AT %IW3 : INT;
  M3_ShipRate AT %ID51 : REAL;
  M3_ShipCycle AT %ID52 : REAL;
  M3_OutfeedBlock AT %QX1.6 : BOOL;
  M3_StartBtn AT %IX2.5 : BOOL;
  M3_StopBtn AT %IX2.6 : BOOL;
  M3_ResetBtn AT %IX2.7 : BOOL;
  M3_Light AT %QW2 : INT;
END_VAR

PROGRAM M1Inspection
(* M1 Infeed & Inspection: feeds boxes, rejects those too tall or of unknown colour, hands good boxes to M2 *)
VAR CONSTANT
  JamTime : TIME := T#4s;          (* a box in front of one eye this long while the belt runs is a jam *)
  RejectPulse : TIME := T#600ms;   (* how long the reject diverter stays out *)
  Speed : REAL := 0.5;             (* belt speed, m/s *)
  Pitch : REAL := 1.4;             (* belt travel between two new boxes, m *)
END_VAR
VAR
  Init : BOOL;
  Started : BOOL;
  Run : BOOL;
  Faulted : BOOL;
  Hold : BOOL;                     (* a box waits at the hand-over point until M2 is ready *)
  AlarmJam : BOOL;
  AlarmDown : BOOL;                (* M2's heartbeat stopped *)
  StartEdge : R_TRIG;
  StopEdge : R_TRIG;
  ResetEdge : R_TRIG;
  InspectIn : R_TRIG;
  InspectOut : F_TRIG;
  RejectIn : R_TRIG;
  ExitOut : F_TRIG;
  InspectF : TOF;                  (* eyes are debounced: a box must be gone 200 ms before the next one counts *)
  RejectF : TOF;
  ExitF : TOF;
  Clock : TON;                     (* runs freely for an hour, then restarts; the program counts its elapsed time *)
  ClockNow : DINT;                 (* tenths of a second on the clock *)
  ClockDone : DINT;                (* tenths of a second already counted *)
  Ticks : DINT;                    (* tenths of a second since start-up *)
  Tenths : INT;
  LastGoodTicks : DINT;
  HbWatch : TON;
  LastHb : INT;
  JamInspect : TON;
  JamReject : TON;
  JamExit : TON;
  Push : TOF;
  RejectNow : BOOL;
  Travel : REAL;                   (* belt travel since the last new box, m *)
  ExitTravel : REAL;               (* belt travel since the last box left M1, m *)
  LastSpawn : DINT;
  ColourSeen : R_TRIG;
  CQ : ARRAY[1..4] OF INT;         (* colours read, of boxes not yet at the height gate, oldest first *)
  CCount : INT;
  BoxColour : INT;
  TooTall : BOOL;
  QColour : ARRAY[1..8] OF INT;    (* boxes between the height gate and the reject diverter, oldest first; 0 = reject *)
  QCount : INT;
  XColour : ARRAY[1..8] OF INT;    (* good boxes between the reject diverter and the hand-over point *)
  Seq : INT;                       (* sequence number of the last box handed to M2, 1..8191 *)
  XCount : INT;
  c : INT;
  i : INT;
END_VAR
  (* 1 inputs *)
  IF NOT Init THEN
    FOR i := 1 TO 8 DO QColour[i] := 0; XColour[i] := 0; END_FOR;
    FOR i := 1 TO 4 DO CQ[i] := 0; END_FOR;
    LastHb := M1_in_M2_Heartbeat;
    LastSpawn := M1_SpawnCount;
    Travel := Pitch;
    ExitTravel := Pitch;
    Init := TRUE;
  END_IF;
  StartEdge(CLK := M1_StartBtn);
  StopEdge(CLK := M1_StopBtn);
  ResetEdge(CLK := M1_ResetBtn);
  InspectF(IN := M1_InspectEye, PT := T#200ms);
  RejectF(IN := M1_RejectEye, PT := T#200ms);
  ExitF(IN := M1_ExitEye, PT := T#200ms);
  InspectIn(CLK := InspectF.Q);
  InspectOut(CLK := InspectF.Q);
  RejectIn(CLK := RejectF.Q);
  ExitOut(CLK := ExitF.Q);
  IF ExitOut.Q THEN ExitTravel := 0.0; END_IF;
  Clock(IN := NOT Clock.Q, PT := T#1h);   (* restarting it each tick would lose a scan per tick: here one per hour *)
  ClockNow := TIME_TO_DINT(Clock.ET) / 100;
  IF ClockNow < ClockDone THEN ClockDone := ClockDone - 36000; END_IF;   (* the clock restarted *)
  IF ClockDone < ClockNow THEN   (* one tenth per scan; a slow scan is caught up in the next ones *)
    ClockDone := ClockDone + 1;
    Ticks := Ticks + 1;
    IF M1_BeltRun THEN Travel := Travel + Speed * 0.1; ExitTravel := ExitTravel + Speed * 0.1; END_IF;
    Tenths := Tenths + 1;
    IF Tenths >= 10 THEN
      Tenths := 0;
      IF M1_out_Heartbeat >= 32767 THEN M1_out_Heartbeat := 0; ELSE M1_out_Heartbeat := M1_out_Heartbeat + 1; END_IF;
      IF M1_State = 2 THEN M1_RunSeconds := M1_RunSeconds + 1; END_IF;
    END_IF;
  END_IF;
  HbWatch(IN := M1_in_M2_Heartbeat = LastHb, PT := T#3s);
  LastHb := M1_in_M2_Heartbeat;
  JamInspect(IN := M1_BeltRun AND M1_InspectEye, PT := JamTime);
  JamReject(IN := M1_BeltRun AND M1_RejectEye, PT := JamTime);
  JamExit(IN := M1_BeltRun AND M1_ExitEye, PT := JamTime);

  (* 2 states *)
  IF JamInspect.Q OR JamReject.Q OR JamExit.Q THEN AlarmJam := TRUE; END_IF;
  IF HbWatch.Q THEN AlarmDown := TRUE; END_IF;
  IF ResetEdge.Q THEN AlarmJam := FALSE; AlarmDown := FALSE; END_IF;   (* latched again next scan if the cause is still there *)
  IF ResetEdge.Q THEN   (* Reset stops the machine and forgets the boxes it tracked; boxes left on the belt are rejected or run off, never sorted wrong *)
    CCount := 0; QCount := 0; XCount := 0; BoxColour := 0; TooTall := FALSE;
  END_IF;
  Faulted := AlarmJam OR AlarmDown;
  IF StopEdge.Q OR ResetEdge.Q OR NOT LineOn THEN Started := FALSE; END_IF;   (* Reset also stops: Start runs the machine again *)
  IF Faulted THEN
    Started := FALSE;
  ELSIF StartEdge.Q AND LineOn THEN
    Started := TRUE;
  END_IF;
  Run := Started;
  Hold := NOT M1_in_M2_ReadyToReceive AND (M1_ExitEye OR ExitTravel < Pitch);   (* also stop while the last box is still close behind the hand-over: a box M2 has stopped there would be closed up on *)
  IF Faulted THEN M1_State := 9;
  ELSIF NOT Run THEN M1_State := 0;
  ELSIF Hold THEN M1_State := 4;
  ELSE M1_State := 2;
  END_IF;

  (* tracking: boxes move only while the belt runs, so this follows the belt whatever the state *)
  IF M1_SpawnCount <> LastSpawn THEN
    LastSpawn := M1_SpawnCount;
    Travel := 0.0;
  END_IF;
  ColourSeen(CLK := M1_Colour <> 0);
  IF ColourSeen.Q AND CCount < 4 THEN
    CCount := CCount + 1;
    CQ[CCount] := M1_Colour;
  END_IF;
  IF InspectIn.Q THEN
    BoxColour := 0;   (* no colour read: unknown, rejected *)
    IF CCount > 0 THEN
      BoxColour := CQ[1];
      FOR i := 1 TO CCount - 1 DO CQ[i] := CQ[i + 1]; END_FOR;
      CCount := CCount - 1;
    END_IF;
    TooTall := FALSE;
  END_IF;
  IF M1_InspectEye AND NOT M1_HeightOk THEN TooTall := TRUE; END_IF;
  IF InspectOut.Q AND QCount < 8 THEN
    QCount := QCount + 1;
    IF TooTall THEN QColour[QCount] := 0; ELSE QColour[QCount] := BoxColour; END_IF;
    M1_LastColour := BoxColour;
  END_IF;
  IF RejectIn.Q AND QCount > 0 THEN
    c := QColour[1];
    FOR i := 1 TO QCount - 1 DO QColour[i] := QColour[i + 1]; END_FOR;
    QCount := QCount - 1;
    IF c = 0 THEN
      RejectNow := TRUE;
      M1_RejectCount := M1_RejectCount + 1;
    ELSIF XCount < 8 THEN
      XCount := XCount + 1;
      XColour[XCount] := c;
    END_IF;
  END_IF;
  IF ExitOut.Q AND XCount > 0 THEN
    IF Seq >= 8191 THEN Seq := 1; ELSE Seq := Seq + 1; END_IF;
    M1_out_PartToken := Seq * 4 + XColour[1];   (* sequence number and colour in one value: they cannot arrive apart *)
    FOR i := 1 TO XCount - 1 DO XColour[i] := XColour[i + 1]; END_FOR;
    XCount := XCount - 1;
    M1_GoodCount := M1_GoodCount + 1;
    M1_CycleTimeMs := (Ticks - LastGoodTicks) * 100;
    LastGoodTicks := Ticks;
  END_IF;

  (* 3 outputs *)
  Push(IN := RejectNow, PT := RejectPulse);
  RejectNow := FALSE;
  M1_Reject := Push.Q;
  M1_BeltRun := Run AND NOT Hold;
  M1_SpawnRun := Run AND NOT Hold AND Travel >= Pitch;   (* keeps the gap between boxes even after a hold *)
  M1_BeltSpeedCmd := Speed;
  IF M1_State = 2 THEN M1_Light := 1; ELSIF M1_State = 9 THEN M1_Light := 4; ELSIF M1_State = 0 THEN M1_Light := 0; ELSE M1_Light := 2; END_IF;

  (* 4 data *)
  IF M1_BeltRun THEN M1_BeltSpeed := Speed; ELSE M1_BeltSpeed := 0.0; END_IF;
  M1_AlarmWord := 0;
  IF AlarmJam THEN M1_AlarmWord := M1_AlarmWord + 1; END_IF;
  IF AlarmDown THEN M1_AlarmWord := M1_AlarmWord + 4; END_IF;
END_PROGRAM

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

PROGRAM Link
(* Stands in for the ToddySoft Simulation Bridge: every 100 ms (300 ms when Slow) it copies each machine's hand-over values to the
   machines that read them, and the office switch to LineOn. A value is therefore up to that old when it arrives. *)
VAR_INPUT
  SwitchOn : BOOL;                 (* the office KNX switch *)
  Slow : BOOL;                     (* test: values arrive after 300 ms instead of 100 ms *)
  FreezeM2 : BOOL;                 (* test: M2's heartbeat stops reaching its neighbours *)
  BlockLane2 : BOOL;               (* test: M2 sees lane 2 as not ready *)
  FreezeLanes : BOOL;              (* test: M3's lane readiness stops reaching M2, as over a slow link *)
END_VAR
VAR
  Sample : TON;
  Delay : TIME;
  Tick : BOOL;
END_VAR
  IF Slow THEN Delay := T#300ms; ELSE Delay := T#100ms; END_IF;
  Sample(IN := TRUE, PT := Delay);
  Tick := Sample.Q;
  IF Tick THEN
    Sample(IN := FALSE, PT := Delay);
    LineOn := SwitchOn;
    M2_in_M1_PartToken := M1_out_PartToken;
    M2_in_M1_Heartbeat := M1_out_Heartbeat;
    M1_in_M2_ReadyToReceive := M2_out_ReadyToReceive;
    IF NOT FreezeM2 THEN
      M1_in_M2_Heartbeat := M2_out_Heartbeat;
      M3_in_M2_Heartbeat := M2_out_Heartbeat;
    END_IF;
    M2_in_M3_Heartbeat := M3_out_Heartbeat;
  END_IF;
  IF Tick AND NOT FreezeLanes THEN
    M2_in_M3_LaneReady1 := M3_out_LaneReady1;
    M2_in_M3_LaneReady2 := M3_out_LaneReady2 AND NOT BlockLane2;
    M2_in_M3_LaneReady3 := M3_out_LaneReady3;
  END_IF;
END_PROGRAM
