(* Multi-vendor line: three machines (M1 inspection, M2 sorter, M3 packing) and Link, which carries the
   hand-over signals between them with a delay, standing in for the ToddySoft Simulation Bridge. *)
VAR_GLOBAL
  (* scene: sensors and actuators of all three machines *)
  M1_BeltRun : BOOL;
  M1_BeltSpeedCmd : REAL;
  M1_SpawnRun : BOOL;
  M1_SpawnCount : DINT;
  M1_Colour : INT;
  M1_HeightOk : BOOL;
  M1_InspectEye : BOOL;
  M1_Reject : BOOL;
  M1_RejectEye : BOOL;
  M1_RejectBinCount : INT;
  M1_ExitEye : BOOL;
  M1_StartBtn : BOOL;
  M1_StopBtn : BOOL;
  M1_ResetBtn : BOOL;
  M1_Light : INT;
  M2_BeltRun : BOOL;
  M2_BeltSpeedCmd : REAL;
  M2_EntryEye : BOOL;
  M2_Divert1 : BOOL;
  M2_Divert2 : BOOL;
  M2_Divert3 : BOOL;
  M2_DivertEye1 : BOOL;
  M2_DivertEye2 : BOOL;
  M2_DivertEye3 : BOOL;
  M2_OverflowCount : INT;
  M2_StartBtn : BOOL;
  M2_StopBtn : BOOL;
  M2_ResetBtn : BOOL;
  M2_Light : INT;
  M3_Lane1Run : BOOL;
  M3_Lane2Run : BOOL;
  M3_Lane3Run : BOOL;
  M3_Stop1 : BOOL;
  M3_Stop2 : BOOL;
  M3_Stop3 : BOOL;
  M3_LaneIn1 : BOOL;
  M3_LaneIn2 : BOOL;
  M3_LaneIn3 : BOOL;
  M3_LaneOut1 : BOOL;
  M3_LaneOut2 : BOOL;
  M3_LaneOut3 : BOOL;
  M3_OutfeedRun : BOOL;
  M3_OutfeedSpeedCmd : REAL;
  M3_OutfeedEndEye : BOOL;
  M3_ShipCount : INT;
  M3_ShipRate : REAL;
  M3_ShipCycle : REAL;
  M3_OutfeedBlock : BOOL;
  M3_StartBtn : BOOL;
  M3_StopBtn : BOOL;
  M3_ResetBtn : BOOL;
  M3_Light : INT;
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
PROGRAM M1Inspection
END_PROGRAM
PROGRAM M2Sorter
VAR_INPUT
END_VAR
END_PROGRAM
PROGRAM M3Packing
VAR_INPUT
  DownstreamStop : BOOL;    (* operator/test: shipping refuses boxes *)
END_VAR
END_PROGRAM
PROGRAM Link
VAR_INPUT
  SwitchOn : BOOL;               (* the office KNX switch *)
  Delay : TIME := T#100ms;       (* how late a hand-over value reaches the other PLC *)
  FreezeM2 : BOOL;               (* test: M2's heartbeat stops reaching its neighbours *)
END_VAR
END_PROGRAM
