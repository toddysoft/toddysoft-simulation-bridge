(* Multi-vendor line: three machines (M1 inspection, M2 sorter, M3 packing) and Link, which carries the
   hand-over signals between them with a delay, standing in for the ToddySoft Simulation Bridge. *)
VAR_GLOBAL
  (* scene: sensors and actuators of all three machines *)
  (* hand-over: each machine's own values (_out_) and what Link delivered to its neighbours (_in_) *)
  M1_out_PartSeq : INT;
  M2_in_M1_PartSeq : INT;
  M1_out_PartColour : INT;
  M2_in_M1_PartColour : INT;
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
