PROGRAM Link
VAR_INPUT
  SwitchOn : BOOL;               (* the office KNX switch *)
  Delay : TIME := T#100ms;       (* how late a hand-over value reaches the other PLC *)
  FreezeM2 : BOOL;               (* test: M2's heartbeat stops reaching its neighbours *)
END_VAR
END_PROGRAM
