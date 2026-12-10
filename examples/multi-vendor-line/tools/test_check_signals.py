"""Tests for check_signals.py and for the signal table itself. Run: python3 -m unittest discover examples/multi-vendor-line"""
import csv
import os
import subprocess
import sys
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
CHECKER = os.path.join(HERE, "check_signals.py")
TABLE = os.path.join(HERE, "..", "signals.csv")

HEADER = "signal,machine,kind,type,oip_tag,s7_symbol,ads_symbol,umas_symbol,from,description\n"
SMALL = HEADER + (
    'Eye,M1,sensor,BOOL,M1_Eye,"""SimIO"".Eye",,,,eye\n'
    'PartSeq,M1,handover,INT,,"""Line"".PartSeq",,,,seq\n'
    'M1_PartSeq,M2,handover,INT,,,GVL_Line.M1_PartSeq,,M1,seq\n'
    'LineOn,M3,line,BOOL,,,,Line_LineOn,KNX,on\n'
    'State,M3,data,INT,,,,Line_State,,state\n'
)


def run(table_text, files, dialect):
    with tempfile.TemporaryDirectory() as d:
        table = os.path.join(d, "signals.csv")
        with open(table, "w") as f:
            f.write(table_text)
        src = os.path.join(d, "src")
        os.mkdir(src)
        for name, text in files.items():
            with open(os.path.join(src, name), "w") as f:
                f.write(text)
        p = subprocess.run([sys.executable, "-I", CHECKER, table, src, "--dialect", dialect],
                           capture_output=True, text=True)
        return p.returncode, p.stderr


S7_OK = {
    "SimIO.db": 'DATA_BLOCK "SimIO"\n{ S7_Optimized_Access := \'TRUE\' }\n   VAR\n      Eye : Bool;   // the eye\n'
                '   END_VAR\nBEGIN\nEND_DATA_BLOCK\n',
    "Line.db": 'DATA_BLOCK "Line"\n   VAR\n      PartSeq { S7_SetPoint := \'False\'} : Int;\n   END_VAR\nBEGIN\n'
               'END_DATA_BLOCK\n',
}


class CheckerTest(unittest.TestCase):

    def test_all_declared_passes(self):
        code, err = run(SMALL, S7_OK, "s7")
        self.assertEqual(code, 0, err)

    def test_missing_symbol_is_reported(self):
        files = dict(S7_OK)
        files["Line.db"] = 'DATA_BLOCK "Line"\n   VAR\n      Other : Int;\n   END_VAR\nBEGIN\nEND_DATA_BLOCK\n'
        code, err = run(SMALL, files, "s7")
        self.assertEqual(code, 1)
        self.assertIn('"Line".PartSeq', err)

    def test_symbol_in_the_wrong_block_is_missing(self):
        files = {"SimIO.db": 'DATA_BLOCK "SimIO"\n VAR\n  Eye : Bool;\n  PartSeq : Int;\n END_VAR\nBEGIN\nEND_DATA_BLOCK\n'}
        code, err = run(SMALL, files, "s7")
        self.assertEqual(code, 1)
        self.assertIn('"Line".PartSeq', err)

    def test_wrong_type_is_reported(self):
        files = dict(S7_OK)
        files["SimIO.db"] = 'DATA_BLOCK "SimIO"\n   VAR\n      Eye : Int;\n   END_VAR\nBEGIN\nEND_DATA_BLOCK\n'
        code, err = run(SMALL, files, "s7")
        self.assertEqual(code, 1)
        self.assertIn('"SimIO".Eye', err)
        self.assertIn("BOOL", err)

    def test_located_variable_is_refused(self):
        files = dict(S7_OK)
        files["Main.scl"] = 'FUNCTION_BLOCK "X"\n VAR\n  Eye AT %IX0.0 : BOOL;\n END_VAR\nEND_FUNCTION_BLOCK\n'
        code, err = run(SMALL, files, "s7")
        self.assertEqual(code, 1)
        self.assertIn("%IX0.0", err)

    def test_names_in_comments_do_not_count(self):
        files = dict(S7_OK)
        files["Line.db"] = ('DATA_BLOCK "Line"\n   VAR\n      (* PartSeq : Int; *)\n      // PartSeq : Int;\n'
                            '   END_VAR\nBEGIN\nEND_DATA_BLOCK\n')
        code, err = run(SMALL, files, "s7")
        self.assertEqual(code, 1)
        self.assertIn('"Line".PartSeq', err)

    def test_twincat_declaration_cdata_only(self):
        gvl = ('<?xml version="1.0" encoding="utf-8"?>\n<TcPlcObject Version="1.1.0.1">\n'
               '  <GVL Name="GVL_Line" Id="{00000000-0000-0000-0000-000000000001}">\n'
               '    <Declaration><![CDATA[{attribute \'qualified_only\'}\nVAR_GLOBAL\n  M1_PartSeq : INT;\nEND_VAR\n]]>'
               '</Declaration>\n  </GVL>\n</TcPlcObject>\n')
        table = HEADER + 'M1_PartSeq,M2,handover,INT,,,GVL_Line.M1_PartSeq,,M1,seq\n'
        self.assertEqual(run(table, {"GVL_Line.TcGVL": gvl}, "twincat")[0], 0)
        outside = gvl.replace("  M1_PartSeq : INT;\n", "").replace("</TcPlcObject>", "<!-- M1_PartSeq : INT; -->\n</TcPlcObject>")
        code, err = run(table, {"GVL_Line.TcGVL": outside}, "twincat")
        self.assertEqual(code, 1)
        self.assertIn("GVL_Line.M1_PartSeq", err)

    def test_xsy_variables(self):
        xsy = ('<?xml version="1.0" encoding="UTF-8" standalone="yes"?>\n<VariablesExchangeFile>\n<dataBlock>\n'
               '<variables name="Line_LineOn" typeName="BOOL"></variables>\n'
               '<variables name="Line_State" typeName="INT"></variables>\n</dataBlock>\n</VariablesExchangeFile>\n')
        table = HEADER + 'LineOn,M3,line,BOOL,,,,Line_LineOn,KNX,on\nState,M3,data,INT,,,,Line_State,,state\n'
        self.assertEqual(run(table, {"variables.xsy": xsy}, "m580")[0], 0)
        located = xsy.replace('typeName="INT">', 'typeName="INT" topologicalAddress="%MW100">')
        code, err = run(table, {"variables.xsy": located}, "m580")
        self.assertEqual(code, 1)
        self.assertIn("%MW100", err)

    def test_oip_names(self):
        st = ('VAR_GLOBAL\n  M1_Eye : BOOL;\n  M1_out_PartSeq : INT;\n  M2_in_M1_PartSeq : INT;\n  LineOn : BOOL;\n'
              '  M3_State : INT;\nEND_VAR\n')
        self.assertEqual(run(SMALL, {"line.st": st}, "oip")[0], 0)
        code, err = run(SMALL, {"line.st": st.replace("  M2_in_M1_PartSeq : INT;\n", "")}, "oip")
        self.assertEqual(code, 1)
        self.assertIn("M2_in_M1_PartSeq", err)

    def test_oip_scene_tags_may_be_located(self):
        # in bridge mode the simulator's scene tags sit at the I/O addresses the bridge reads and writes
        st = ('VAR_GLOBAL\n  M1_Eye AT %IX0.0 : BOOL;\n  M1_out_PartSeq : INT;\n  M2_in_M1_PartSeq : INT;\n'
              '  LineOn : BOOL;\n  M3_State : INT;\nEND_VAR\n')
        code, err = run(SMALL, {"line.st": st}, "oip")
        self.assertEqual(code, 0, err)
        code, err = run(SMALL, {"line.st": st.replace("M3_State :", "M3_State AT %MW0 :")}, "oip")
        self.assertEqual(code, 1)
        self.assertIn("M3_State", err)

    def test_wrong_usage(self):
        p = subprocess.run([sys.executable, "-I", CHECKER, "x.csv"], capture_output=True, text=True)
        self.assertEqual(p.returncode, 2)


class SignalTableTest(unittest.TestCase):

    def test_signal_table_is_consistent(self):
        with open(TABLE, newline="") as f:
            rows = list(csv.DictReader(f))
        column = {"M1": "s7_symbol", "M2": "ads_symbol", "M3": "umas_symbol"}
        seen = set()
        senders = {(r["machine"], r["signal"]): r for r in rows if r["kind"] == "handover" and not r["from"]}
        for r in rows:
            where = f'{r["machine"]} {r["signal"]}'
            self.assertNotIn((r["machine"], r["signal"]), seen, where)
            seen.add((r["machine"], r["signal"]))
            self.assertIn(r["type"], ("BOOL", "INT", "DINT", "REAL"), where)
            self.assertIn(r["kind"], ("sensor", "actuator", "handover", "line", "data"), where)
            set_cols = [c for c in column.values() if r[c]]
            self.assertEqual(set_cols, [column[r["machine"]]], where)
            self.assertEqual(bool(r["oip_tag"]), r["kind"] in ("sensor", "actuator"), where)
            if r["kind"] == "handover" and r["from"]:
                sender = senders.get((r["from"], r["signal"].split("_", 1)[1]))
                self.assertIsNotNone(sender, where)
                self.assertEqual(sender["type"], r["type"], where)
            if r["kind"] == "line":
                self.assertEqual(r["from"], "KNX", where)
        for m in ("M1", "M2", "M3"):
            for name in ("State", "GoodCount", "RejectCount", "CycleTimeMs", "BeltSpeed", "AlarmWord", "RunSeconds",
                         "LineOn"):
                self.assertIn((m, name), seen)


if __name__ == "__main__":
    unittest.main()
