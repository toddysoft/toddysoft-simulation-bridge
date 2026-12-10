#!/usr/bin/env python3
"""Write the bridge configuration of the multi-vendor line from its signal table and OIP's I/O list.

    make_config.py <signals.csv> <io-list.csv> -o <config.template.json>
    make_config.py <signals.csv> <io-list.csv> -o <config.json> --knx   # the office KNX switch turns the line on
    make_config.py <signals.csv> --tables          # Markdown signal tables per machine, for the README

The configuration is the bridge's config.json (version 2, as its Export writes it) with placeholders for every site
value: hosts end in .invalid, secrets are CHANGE-ME, the KNX group address is 0/0/1. Import it into the bridge after
filling them in.

Without --knx, each PLC's LineOn is held true by a mapping with the expression `true` (its source, a scene sensor, is
only there because a mapping needs one): the line runs as soon as its machines are started. Set the expression to
`false` to switch the line off.

Exit 0: written. 1: findings, one per line on stderr. 2: wrong usage.
"""
import argparse
import csv
import hashlib
import json
import sys

KNX_GROUP = "0/0/1:DPT1.001"  # the switch's group address, a DPT 1.001 switch value
LINE_ON_SOURCE = "M1_Colour"  # without KNX: the scene sensor the always-true LineOn mappings are attached to
SCENE = {"id": "oip", "name": "OIP", "role": "scene",
         "connectionString": "modbus-tcp://oip-sim.invalid:5020?default-payload-byte-order=LITTLE_ENDIAN_BYTE_SWAP"
                             "&ping-address=coil:1",
         "pollIntervalMs": 5}
PLCS = {
    "M1": {"id": "m1-s7", "name": "M1_S7", "column": "s7_symbol",
           "connectionString": "s7://m1-s7.invalid?auth-ref=m1-s7&min-protocol=v3-tls&tls.pinned-fingerprints=CHANGE-ME&poll-interval-ms=50"},
    "M2": {"id": "m2-twincat", "name": "M2_TwinCAT", "column": "ads_symbol",
           "connectionString": "ads:tls://m2-twincat.invalid?auth-ref=m2-twincat&target-ams-net-id=CHANGE-ME"
                               "&target-ams-port=851"},
    "M3": {"id": "m3-m580", "name": "M3_M580", "column": "umas_symbol",
           "connectionString": "umas:tcp://m3-m580.invalid?unit-identifier=1"},
}
KNX = {"id": "knx", "name": "KNX", "role": "plc",
       "connectionString": "knxnet-ip:udp://knx-gateway.invalid:3671?request-timeout-ms=1000"}
MACHINES = {"M1": "M1 Infeed & Inspection (S7-1500)", "M2": "M2 Sorter (TwinCAT 3)", "M3": "M3 Packing & Outfeed (M580)"}


def read_table(path):
    with open(path, newline="") as f:
        return list(csv.DictReader(f))


def read_io_list(path):
    """(SceneTag dicts as the bridge stores them, sha256 of the file)."""
    with open(path, "rb") as f:
        raw = f.read()
    lines = raw.decode("utf-8-sig").splitlines()
    tags, header = [], None
    for number, line in enumerate(lines, start=1):
        if not line.strip() or line.startswith("#"):
            continue
        fields = next(csv.reader([line]))
        if header is None:
            header = fields
            continue
        row = dict(zip(header, fields))
        tag = {"name": row["Tag"], "address": row["Address"], "type": row["Type"].upper(),
               "direction": "sensor" if row["Address"].startswith("%I") else "actuator"}
        if row.get("Device"):
            tag["device"] = row["Device"]
        tag["line"] = number
        tags.append(tag)
    return tags, "sha256:" + hashlib.sha256(raw).hexdigest()


def symbol(row):
    return row[PLCS[row["machine"]]["column"]]


def build(rows, io_tags, io_hash, knx=False):
    findings, mappings = [], []
    scene = {t["name"]: t for t in io_tags}

    def ref(connection, address):
        return {"connectionId": connection, "address": address}

    def add(mapping_id, source, target, transformation=None):
        mappings.append({"id": mapping_id, "source": source, "target": target, "enabled": True,
                         **({"transformation": transformation} if transformation else {})})

    for r in rows:
        machine, kind, plc = r["machine"], r["kind"], PLCS[r["machine"]]
        if kind in ("sensor", "actuator"):
            t = scene.get(r["oip_tag"])
            if t is None:
                findings.append(f"{r['oip_tag']}: not in the I/O list")
                continue
            if t["type"] != r["type"] or t["direction"] != kind:
                findings.append(f"{r['oip_tag']}: the I/O list has {t['type']} {t['direction']}, "
                                f"the table says {r['type']} {kind}")
                continue
            ends = (ref("oip", t["address"]), ref(plc["id"], symbol(r)))
            add(f"{machine}.{r['signal']}".lower(), *(ends if kind == "sensor" else ends[::-1]))
        elif kind == "handover" and r["from"]:
            sender = [s for s in rows if s["kind"] == "handover" and not s["from"] and s["machine"] == r["from"]
                      and f"{r['from']}_{s['signal']}" == r["signal"]]
            if not sender:
                findings.append(f"{machine} {r['signal']}: no sender row (machine {r['from']}, "
                                f"signal {r['signal'][len(r['from']) + 1:]})")
                continue
            add(f"{machine}.{r['signal']}".lower(), ref(PLCS[r["from"]]["id"], symbol(sender[0])),
                ref(plc["id"], symbol(r)))
        elif kind == "line" and knx:
            add(f"{machine}.lineon".lower(), ref(KNX["id"], KNX_GROUP), ref(plc["id"], symbol(r)))
        elif kind == "line":
            add(f"{machine}.lineon".lower(), ref("oip", scene[LINE_ON_SOURCE]["address"]), ref(plc["id"], symbol(r)),
                {"expression": "true"})

    targets = {}
    for m in mappings:
        key = (m["target"]["connectionId"], m["target"]["address"])
        if key in targets:
            findings.append(f"{key[1]}: written by {targets[key]} and {m['id']}")
        targets[key] = m["id"]

    connections = [SCENE] + [{"id": p["id"], "name": p["name"], "role": "plc",
                              "connectionString": p["connectionString"]} for p in PLCS.values()] + ([KNX] if knx else [])
    config = {
        "version": 2,
        "simulator": "oip",
        "paused": False,
        "watchdog": {"enabled": True, "timeoutMs": 1000},
        "connections": connections,
        "tags": [],
        "ioList": {"path": "CHANGE-ME/examples/multi-vendor-line/oip/io-list.csv", "fileHash": io_hash,
                   "tags": io_tags},
        "mappings": mappings,
    }
    return config, findings


def tables(rows):
    out = []
    for machine, title in MACHINES.items():
        out += [f"### {title}", "", "| Signal | Kind | Type | PLC symbol | OIP tag / from | Description |",
                "|---|---|---|---|---|---|"]
        for r in rows:
            if r["machine"] != machine:
                continue
            where = f"`{r['oip_tag']}`" if r["oip_tag"] else (r["from"] or "")
            out.append(f"| {r['signal']} | {r['kind']} | {r['type']} | `{symbol(r)}` | {where} | {r['description']} |")
        out.append("")
    out += ["### Production data", "",
            "Read by later data platforms, not mapped by the bridge. The same name means the same on every machine.", "",
            "| Name | Type | Meaning | " + " | ".join(f"{m} symbol" for m in MACHINES) + " |",
            "|---|---|---|" + "---|" * len(MACHINES)]
    data = [r for r in rows if r["kind"] == "data"]
    for name in dict.fromkeys(r["signal"] for r in data):
        of = {r["machine"]: r for r in data if r["signal"] == name}
        first = next(iter(of.values()))
        cells = [f"`{symbol(of[m])}`" if m in of else "—" for m in MACHINES]
        out.append(f"| {name} | {first['type']} | {first['description']} | " + " | ".join(cells) + " |")
    out.append("")
    return "\n".join(out)


def main(argv):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("table")
    parser.add_argument("io_list", nargs="?")
    parser.add_argument("-o", dest="output")
    parser.add_argument("--tables", action="store_true")
    parser.add_argument("--knx", action="store_true", help="the office KNX switch turns the line on")
    args = parser.parse_args(argv)
    if args.tables == bool(args.io_list or args.output) or (not args.tables and not (args.io_list and args.output)):
        parser.error("give <io-list.csv> -o <file>, or --tables")
    rows = read_table(args.table)
    if args.tables:
        print(tables(rows))
        return 0
    config, findings = build(rows, *read_io_list(args.io_list), knx=args.knx)
    for finding in findings:
        print(finding, file=sys.stderr)
    if findings:
        return 1
    with open(args.output, "w") as f:
        json.dump(config, f, indent=2)
        f.write("\n")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
