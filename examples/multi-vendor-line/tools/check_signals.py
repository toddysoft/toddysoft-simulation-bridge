#!/usr/bin/env python3
"""Check that a PLC program declares every name the signal table gives its dialect, with the table's type, and that
it declares no located variable (AT, %I/%Q/%M). The one exception is the simulator's program (dialect oip): its
scene tags sit at the I/O addresses the bridge reads and writes.

    check_signals.py <signals.csv> <source-dir> --dialect oip|s7|twincat|m580

Exit 0: all good. 1: findings, one per line on stderr. 2: wrong usage.
"""
import argparse
import csv
import os
import re
import sys

EXTENSIONS = {
    "oip": (".st",),
    "s7": (".scl", ".db"),
    "twincat": (".TcGVL", ".TcPOU"),
    "m580": (".st", ".xsy"),
}
COLUMN = {"s7": "s7_symbol", "twincat": "ads_symbol", "m580": "umas_symbol"}

DECL_BLOCK = re.compile(r"\b(VAR(?:_[A-Z_]+)?|STRUCT)\b(.*?)\bEND_(?:VAR|STRUCT)\b", re.S | re.I)
DECL = re.compile(r"^\s*([A-Za-z_]\w*(?:\s*,\s*[A-Za-z_]\w*)*)\s*(AT\s+%\S+)?\s*:\s*([A-Za-z_]\w*)", re.I)
LOCATED = re.compile(r"%[IQM][XBWDL]?\d+(?:\.\d+)?", re.I)


def strip_comments(text):
    text = re.sub(r"\(\*.*?\*\)", " ", text, flags=re.S)
    text = re.sub(r"//[^\n]*", " ", text)
    return re.sub(r"\{[^{}]*\}", " ", text)  # SCL attributes and TwinCAT pragmas


def declarations(text):
    """(name, type, located-address or None) for every declaration in VAR/STRUCT blocks of ST-like text."""
    found = []
    for block in DECL_BLOCK.finditer(strip_comments(text)):
        for statement in block.group(2).split(";"):
            m = DECL.match(statement)
            if not m:
                continue
            located = m.group(2)
            for name in re.split(r"\s*,\s*", m.group(1).strip()):
                found.append((name, m.group(3).upper(), located.split()[-1] if located else None))
    return found


def scan(dialect, directory):
    """{qualified name: type} and a list of located findings."""
    declared, located = {}, []

    def add(prefix, text, path):
        for name, typ, at in declarations(text):
            declared[prefix + name] = typ
            if at:
                located.append(f"{path}: {name} is located at {at}")

    for entry in sorted(os.listdir(directory)):
        path = os.path.join(directory, entry)
        if not entry.endswith(EXTENSIONS[dialect]) or not os.path.isfile(path):
            continue
        with open(path, encoding="utf-8-sig") as f:
            text = f.read()
        if dialect == "s7":
            blocks = list(re.finditer(r'DATA_BLOCK\s+"([^"]+)"(.*?)END_DATA_BLOCK', text, re.S))
            for b in blocks:
                add(f'"{b.group(1)}".', b.group(2), path)
            rest = re.sub(r'DATA_BLOCK\s+"[^"]+".*?END_DATA_BLOCK', " ", text, flags=re.S)
            add("\0local.", rest, path)
        elif dialect == "twincat":
            gvl = re.search(r'<GVL\s+Name="([^"]+)"', text)
            for cdata in re.findall(r"<Declaration><!\[CDATA\[(.*?)\]\]></Declaration>", text, re.S):
                add(f"{gvl.group(1)}." if gvl else "\0local.", cdata, path)
        elif dialect == "m580" and entry.endswith(".xsy"):
            for attrs in re.findall(r"<variables\s+([^>]*)>", text):
                name = re.search(r'\bname="([^"]+)"', attrs)
                typ = re.search(r'\btypeName="([^"]+)"', attrs)
                at = re.search(r'\btopologicalAddress="([^"]+)"', attrs)
                if name and typ:
                    declared[name.group(1)] = typ.group(1).upper()
                    if at:
                        located.append(f"{path}: {name.group(1)} is located at {at.group(1)}")
        else:
            add("", text, path)
        for statement in re.findall(r"\bAT\s+(%\S+)", strip_comments(text)):
            finding = f"{path}: AT {statement.rstrip(';')}"
            if not any(statement.rstrip(";") in x for x in located):
                located.append(finding)
    return declared, located


def required(dialect, rows):
    """{name: type} the dialect must declare."""
    need = {}
    for r in rows:
        if dialect == "oip":
            if r["kind"] in ("sensor", "actuator"):
                need[r["oip_tag"]] = r["type"]
            elif r["kind"] == "handover":
                need[f'{r["machine"]}_{"in" if r["from"] else "out"}_{r["signal"]}'] = r["type"]
            elif r["kind"] == "line":
                need["LineOn"] = r["type"]
            else:
                need[f'{r["machine"]}_{r["signal"]}'] = r["type"]
        elif r[COLUMN[dialect]]:
            need[r[COLUMN[dialect]]] = r["type"]
    return need


def main(argv):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("table")
    parser.add_argument("sources")
    parser.add_argument("--dialect", required=True, choices=sorted(EXTENSIONS))
    args = parser.parse_args(argv)
    if not os.path.isfile(args.table) or not os.path.isdir(args.sources):
        parser.error("signal table or source directory not found")
    with open(args.table, newline="") as f:
        rows = list(csv.DictReader(f))
    declared, findings = scan(args.dialect, args.sources)
    if args.dialect == "oip":
        scene = {r["oip_tag"] for r in rows if r["kind"] in ("sensor", "actuator")}
        findings = [f for f in findings
                    if not (m := re.search(r": (\w+) is located at ", f)) or m.group(1) not in scene]
    for name, typ in sorted(required(args.dialect, rows).items()):
        if name not in declared:
            findings.append(f"missing: {name} : {typ}")
        elif declared[name] != typ:
            findings.append(f"wrong type: {name} is {declared[name]}, the table says {typ}")
    for finding in findings:
        print(finding, file=sys.stderr)
    return 1 if findings else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
