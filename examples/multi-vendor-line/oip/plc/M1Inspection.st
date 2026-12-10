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
