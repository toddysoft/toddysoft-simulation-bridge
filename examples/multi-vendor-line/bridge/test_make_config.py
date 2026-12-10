"""Tests for make_config.py. Run: python3 -m unittest discover examples/multi-vendor-line"""
import csv
import json
import os
import re
import subprocess
import sys
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
GENERATOR = os.path.join(HERE, "make_config.py")
EXAMPLE = os.path.join(HERE, "..")
TABLE = os.path.join(EXAMPLE, "signals.csv")
IO_LIST = os.path.join(EXAMPLE, "oip", "io-list.csv")


def generate(table=TABLE, io_list=IO_LIST, *options):
    with tempfile.TemporaryDirectory() as d:
        out = os.path.join(d, "config.json")
        p = subprocess.run([sys.executable, "-I", GENERATOR, table, io_list, "-o", out, *options],
                           capture_output=True, text=True)
        config = None
        if p.returncode == 0:
            with open(out) as f:
                config = json.load(f)
        return p.returncode, p.stderr, config


def rows():
    with open(TABLE, newline="") as f:
        return list(csv.DictReader(f))


class MakeConfigTest(unittest.TestCase):

    @classmethod
    def setUpClass(cls):
        code, err, cls.config = generate()
        assert code == 0, err
        cls.conn = {c["name"]: c for c in cls.config["connections"]}
        cls.name_of = {c["id"]: c["name"] for c in cls.config["connections"]}
        cls.scene = {t["name"]: t["address"] for t in cls.config["ioList"]["tags"]}

    def ends(self):
        """(source connection name, source address, target connection name, target address) per mapping."""
        return [(self.name_of[m["source"]["connectionId"]], m["source"]["address"],
                 self.name_of[m["target"]["connectionId"]], m["target"]["address"]) for m in self.config["mappings"]]

    def test_format(self):
        self.assertEqual(2, self.config["version"])
        self.assertEqual("oip", self.config["simulator"])
        self.assertEqual({"enabled": True, "timeoutMs": 1000}, self.config["watchdog"])
        self.assertEqual(["OIP", "M1_S7", "M2_TwinCAT", "M3_M580"], [c["name"] for c in self.config["connections"]])
        self.assertEqual("scene", self.conn["OIP"]["role"])
        self.assertTrue(all(c["role"] == "plc" for n, c in self.conn.items() if n != "OIP"))
        self.assertEqual(len(self.config["mappings"]), len({m["id"] for m in self.config["mappings"]}))

    def test_every_signal_mapped_once(self):
        ends = self.ends()
        plc = {"M1": "M1_S7", "M2": "M2_TwinCAT", "M3": "M3_M580"}
        column = {"M1": "s7_symbol", "M2": "ads_symbol", "M3": "umas_symbol"}
        expected = []
        table = rows()
        for r in table:
            symbol = r[column[r["machine"]]]
            if r["kind"] == "sensor":
                expected.append(("OIP", self.scene[r["oip_tag"]], plc[r["machine"]], symbol))
            elif r["kind"] == "actuator":
                expected.append((plc[r["machine"]], symbol, "OIP", self.scene[r["oip_tag"]]))
            elif r["kind"] == "handover" and r["from"]:
                sender = next(s for s in table if s["kind"] == "handover" and not s["from"]
                              and s["machine"] == r["from"] and f'{r["from"]}_{s["signal"]}' == r["signal"])
                expected.append((plc[r["from"]], sender[column[r["from"]]], plc[r["machine"]], symbol))
            elif r["kind"] == "line":
                expected.append(("OIP", self.scene["M1_Colour"], plc[r["machine"]], symbol))
        self.assertEqual(sorted(expected), sorted(ends))
        data = {r[column[r["machine"]]] for r in table if r["kind"] == "data"}
        self.assertFalse(data & {e[1] for e in ends} | data & {e[3] for e in ends}, "data rows are not mapped")

    def test_actuator_has_one_writer(self):
        targets = [(e[2], e[3]) for e in self.ends()]
        self.assertEqual(len(targets), len(set(targets)))

    def test_line_is_on_without_knx(self):
        # without the switch, each PLC's LineOn is held true: a mapping whose expression ignores its source
        line = [m for m in self.config["mappings"] if m["id"].endswith(".lineon")]
        self.assertEqual(3, len(line))
        self.assertTrue(all(m["transformation"] == {"expression": "true"} for m in line), line)
        self.assertTrue(all("transformation" not in m for m in self.config["mappings"] if m not in line))

    def test_knx_is_only_a_source(self):
        # with --knx the switch drives LineOn; it is read, never written: nothing goes back onto the KNX bus
        code, err, config = generate(TABLE, IO_LIST, "--knx")
        self.assertEqual(0, code, err)
        name_of = {c["id"]: c["name"] for c in config["connections"]}
        self.assertEqual(["OIP", "M1_S7", "M2_TwinCAT", "M3_M580", "KNX"], [c["name"] for c in config["connections"]])
        self.assertEqual("knxnet-ip:udp://knx-gateway.invalid:3671?request-timeout-ms=1000",
                         config["connections"][-1]["connectionString"])
        ends = [(name_of[m["source"]["connectionId"]], m["source"]["address"],
                 name_of[m["target"]["connectionId"]], m["target"]["address"]) for m in config["mappings"]]
        self.assertTrue(all("transformation" not in m for m in config["mappings"]))
        knx = [e for e in ends if "KNX" in (e[0], e[2])]
        self.assertEqual(3, len(knx))
        self.assertTrue(all(e[0] == "KNX" and e[2] != "KNX" for e in knx), knx)
        self.assertEqual({("M1_S7", '"Line".LineOn'), ("M2_TwinCAT", "GVL_Line.LineOn"), ("M3_M580", "Line_LineOn")},
                         {(e[2], e[3]) for e in knx})
        self.assertEqual({"0/0/1:DPT1.001"}, {e[1] for e in knx})

    def test_connection_strings(self):
        self.assertEqual("modbus-tcp://oip-sim.invalid:5020?default-payload-byte-order=LITTLE_ENDIAN_BYTE_SWAP"
                         "&ping-address=coil:1", self.conn["OIP"]["connectionString"])
        self.assertEqual("s7://m1-s7.invalid?auth-ref=m1-s7&min-protocol=v3-tls&tls.pinned-fingerprints=CHANGE-ME&poll-interval-ms=50",
                         self.conn["M1_S7"]["connectionString"])
        self.assertEqual("ads:tls://m2-twincat.invalid?auth-ref=m2-twincat&target-ams-net-id=CHANGE-ME&target-ams-port=851",
                         self.conn["M2_TwinCAT"]["connectionString"])
        self.assertEqual("umas:tcp://m3-m580.invalid?unit-identifier=1", self.conn["M3_M580"]["connectionString"])

    def test_no_site_values(self):
        text = json.dumps(self.config)
        self.assertIsNone(re.search(r"\b(\d{1,3}\.){3}\d{1,3}\b", text), "no IPv4 literal")
        for c in self.config["connections"]:
            host = re.match(r"[a-z0-9-]+:(?:[a-z]+:)?//([^:/?]+)", c["connectionString"]).group(1)
            self.assertTrue(host.endswith(".invalid"), c["connectionString"])
            for key, value in re.findall(r"[?&]([^=&]+)=([^&]*)", c["connectionString"]):
                if any(s in key for s in ("password", "fingerprint", "net-id", "secret", "key")):
                    self.assertEqual("CHANGE-ME", value, key)
        self.assertNotIn(os.path.expanduser("~"), text, "no path of this machine")

    def test_io_list_block(self):
        io = self.config["ioList"]
        self.assertEqual(52, len(io["tags"]))
        self.assertTrue(io["fileHash"].startswith("sha256:"))
        first = io["tags"][0]
        self.assertEqual({"name": "M1_BeltRun", "address": "%QX0.0", "type": "BOOL", "direction": "actuator",
                          "device": "M1 Belt.runTag", "line": 3}, first)

    def test_missing_io_tag_is_reported(self):
        with tempfile.TemporaryDirectory() as d:
            short = os.path.join(d, "io-list.csv")
            with open(IO_LIST) as f:
                lines = [l for l in f if not l.startswith("M2_EntryEye,")]
            with open(short, "w") as f:
                f.writelines(lines)
            code, err, _ = generate(io_list=short)
        self.assertEqual(1, code)
        self.assertIn("M2_EntryEye", err)

    def test_receiver_without_sender_is_reported(self):
        with tempfile.TemporaryDirectory() as d:
            table = os.path.join(d, "signals.csv")
            with open(TABLE) as f:
                lines = [l for l in f if not l.startswith("PartToken,M1,")]
            with open(table, "w") as f:
                f.writelines(lines)
            code, err, _ = generate(table=table)
        self.assertEqual(1, code)
        self.assertIn("M1_PartToken", err)

    def test_tables_markdown(self):
        p = subprocess.run([sys.executable, "-I", GENERATOR, TABLE, "--tables"], capture_output=True, text=True)
        self.assertEqual(0, p.returncode, p.stderr)
        self.assertEqual(4, len(re.findall(r"^### ", p.stdout, re.M)), "a table per machine and the production data")
        self.assertEqual(3, len(re.findall(r"^\| Signal \|", p.stdout, re.M)))
        self.assertIn('`"SimIO".BeltRun`', p.stdout)
        self.assertIn("`GVL_Line.M1_PartToken`", p.stdout)
        self.assertIn("`Line_BatchesShipped`", p.stdout)
        # the production data: one row per name, its symbol on each PLC that has it
        data = p.stdout[p.stdout.index("### Production data"):]
        self.assertIn('| GoodCount | DINT | good boxes passed on (M1), sorted (M2), shipped (M3) | `"Line".GoodCount` | '
                      '`GVL_Line.GoodCount` | `Line_GoodCount` |', data)
        self.assertIn("| Lane1Count | DINT | boxes sorted into lane 1 | — | `GVL_Line.Lane1Count` | — |", data)
        names = [r["signal"] for r in rows() if r["kind"] == "data"]
        self.assertEqual(len(dict.fromkeys(names)), len(re.findall(r"^\| (?!Name |---)\w+ \|", data, re.M)))

    def test_wrong_usage(self):
        p = subprocess.run([sys.executable, "-I", GENERATOR, TABLE], capture_output=True, text=True)
        self.assertEqual(2, p.returncode)


if __name__ == "__main__":
    unittest.main()
