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
