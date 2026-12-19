#!/usr/bin/env python3
"""Checks a distribution, or measures it. Run from anywhere; needs only Python 3.

    python verify.py record  OUT.json  java -jar target/semantic.jar     # save what the JAR answers
    python verify.py compare OUT.json  target/native/semantic.exe        # the same answers, byte for byte?
    python verify.py measure RECORDS   target/native/semantic.exe        # time, memory and throughput

Every run gets an environment without PATH or JAVA_HOME, so a package cannot lean on an installed Java.
"""
import ctypes
import json
import os
import pathlib
import random
import statistics
import subprocess
import sys
import tempfile
import time

ROOT = pathlib.Path(__file__).resolve().parent.parent
FIX = "fixtures/"
CUSTOMERS = (ROOT / FIX / "customers.csv").read_bytes()
LARGE_XML = b"<list>" + b"".join(b"<p><id>%d</id><name>O&#039;Neil %s</name></p>\n" % (i, b"x" * 200) for i in range(70_000)) + b"</list>"
FIXED_WIDTH = b"id        name          year\n" + b"".join(b"%-9d %-12s %5d\n" % (i, b"Ana Reyes", 1990 + i) for i in range(9))
HIDDEN = {"PATH", "JAVA_HOME", "GRAALVM_HOME", "JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "CLASSPATH"}
ENV = {k: v for k, v in os.environ.items() if k.upper() not in HIDDEN}

# a command line, or one with what is piped in
CASES = [
    "--version", "--help", "infer --help", "shell", "nonsense", "profile missing.csv",
    ["identify", "149.99 USD"], ["identify", "000123"], ["identify", "Philippines"], ["identify", "3:45 PM"],
    ["identify", "₱1,500.00"], ["detect", "Zoë pays ₱1,500.00 in Gdańsk 😀 jane@example.com, INV-12? due 31 Jan 2026"],
    ["parse", "2.5 kg"], ["parse", "+63 917 555 0142"], ["parse", "14.5995, 120.9842"], ["parse", "01/02/2026"],
    ["validate", "value", "GB82 WEST 1234 5698 7654 32", "--type", "iban"], ["validate", "value", "x", "--type", "email"],
    f"scan {FIX}support.txt --format table", f"scan {FIX}application.properties",
    f"variables {FIX}replies.txt --show-values", f"patterns {FIX}transactions.jsonl --format table",
    f"collections {FIX}dataset.json --format table", "collections examples", "profile examples --sample 3",
    "check fixtures --format table", f"check {FIX}dataset.json --fail-on warning",
    # Java's own XML messages have to be in the package, and a large document always meets one
    (["columns", "--input-format", "xml"], b"<a><b>1</b><c></a>"), (["columns"], b"<a><b>1</b><c>2</c></b>"),
    (["check", "--format", "table"], LARGE_XML), (["profile", "--max-bytes", "900"], LARGE_XML),
    (["columns", "--format", "table"], FIXED_WIDTH), (["columns", "--columns", "id=1-4,name=5-"], b"1001Ana\n1002Ben\n"),
    (["collections", "--recover"], b'{"a":[{"b":1},{"b":2},{"b":'),
    f"compare {FIX}v1.sql {FIX}v2.sql", f"compare {FIX}customers.csv {FIX}customers.json --format text",
    f"validate schema {FIX}v1.sql", f"validate record {FIX}customers.csv --model {FIX}v1.sql --entity Customer",
    "schemaorg search invoice", "schemaorg describe Invoice --format yaml", "schemaorg property paymentDueDate",
    "schemaorg properties LocalBusiness --limit 500", "schemaorg describe Invoize",
    f"schemaorg suggest {FIX}customers.csv", f"schemaorg match {FIX}dataset.json",
    (["profile", "-"], CUSTOMERS), (["columns"], "nom,ville\nZoé,Łódź\n".encode()), (["infer", "-"], CUSTOMERS),
    (["columns"], b"<!DOCTYPE a [<!ENTITY x SYSTEM 'file:///etc/passwd'>]><a>&x;</a>"), (["columns"], b"{bad"),
    (["columns", "--encoding", "windows-1252"], "a,b\né,1\n".encode("cp1252")),
]
for name in ["customers.csv", "transactions.jsonl", "maintenance.yaml", "inventory.xml", "dataset.json", "application.properties"]:
    CASES += [f"profile {FIX}{name}", f"infer {FIX}{name}", f"discover {FIX}{name} --format yaml"]
for kind in ["sql", "java", "json-schema", "openapi", "mermaid", "model"]:
    CASES += [f"generate {kind} {FIX}v1.sql", f"generate {kind} {FIX}maintenance.yaml --accept-suggestions low"]


def normal(case):
    args, stdin = case if isinstance(case, tuple) else (case, b"")
    return (args if isinstance(args, list) else args.split(" ")), stdin


def run(program, args, stdin=b""):
    return subprocess.run(program + args, input=stdin, capture_output=True, cwd=ROOT, env=ENV)


def answers(program):
    out = []
    for case in CASES:
        args, stdin = normal(case)
        r = run(program, args, stdin)
        # picocli ends help lines the way the platform does
        out.append({"args": args, "exit": r.returncode, "out": r.stdout.decode("utf-8").replace("\r\n", "\n"),
                    "err": r.stderr.decode("utf-8").replace("\r\n", "\n")})
    return out


def compare(expected, program):
    failed = 0
    for want, got in zip(json.loads(pathlib.Path(expected).read_text("utf-8")), answers(program), strict=True):
        for part in ("exit", "out", "err"):
            if want[part] != got[part]:
                failed += 1
                print("DIFFERS", part, ascii(want["args"]), "\n  want", ascii(want[part])[:300], "\n  got ", ascii(got[part])[:300])
    print(f"{len(CASES)} command lines, {failed} differences")
    return 1 if failed else 0


class Counters(ctypes.Structure):
    _fields_ = [("cb", ctypes.c_uint32), ("faults", ctypes.c_uint32), ("peak", ctypes.c_size_t)] + [(f"x{i}", ctypes.c_size_t) for i in range(7)]


def timed(program, args):
    """Wall seconds and peak MiB of one process. A launcher that starts a child is measured as itself only."""
    start = time.perf_counter()
    if os.name == "nt":
        p = subprocess.Popen(program + args, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, cwd=ROOT, env=ENV)
        p.wait()
        seconds = time.perf_counter() - start
        c = Counters(cb=ctypes.sizeof(Counters))
        query = ctypes.WinDLL("psapi").GetProcessMemoryInfo
        query.argtypes = [ctypes.c_void_p, ctypes.c_void_p, ctypes.c_uint32]
        query(int(p._handle), ctypes.byref(c), c.cb)
        return seconds, c.peak / 2**20, p.returncode
    p = subprocess.Popen(program + args, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, cwd=ROOT, env=ENV)
    _, status, usage = os.wait4(p.pid, 0)
    return time.perf_counter() - start, usage.ru_maxrss / 1024, os.waitstatus_to_exitcode(status)


def measure(records, program):
    rng = random.Random(1)
    with tempfile.TemporaryDirectory() as folder:
        big = pathlib.Path(folder) / "transactions.csv"
        with open(big, "w", encoding="utf-8", newline="\n") as f:
            f.write("transactionId,customerEmail,amount,currency,createdAt,status\n")
            for i in range(records):
                f.write(f"TX-{i:07d},user{rng.randrange(records // 4)}@example.com,{rng.randrange(10**6) / 100:.2f},"
                        f"{rng.choice(['USD', 'PHP', 'EUR'])},2026-{i % 12 + 1:02d}-{i % 28 + 1:02d}T10:00:00Z,{rng.choice(['settled', 'pending'])}\n")
        size = big.stat().st_size / 2**20
        for label, args, repeats in [("version", ["--version"], 15), ("identify", ["identify", "149.99 USD"], 15),
                                     ("infer 3 records", ["infer", FIX + "customers.csv"], 15),
                                     ("schemaorg describe", ["schemaorg", "describe", "Invoice"], 15),
                                     (f"profile {records} records", ["profile", str(big)], 5), (f"scan {records} lines", ["scan", str(big)], 3)]:
            runs = [timed(program, args) for _ in range(repeats)]
            assert all(r[2] == 0 for r in runs), (label, runs)
            seconds = statistics.median(r[0] for r in runs)
            rate = f", {records / seconds:,.0f} records/s, {size / seconds:.1f} MiB/s" if "records" in label and records > 100 and "3 " not in label[:8] or "lines" in label else ""
            print(f"{label:28} median {seconds * 1000:7.0f} ms of {repeats}, peak {max(r[1] for r in runs):5.0f} MiB{rate}")
    return 0


def main():
    mode, what, *program = sys.argv[1:]
    first = pathlib.Path(program[0])
    if first.exists():
        program[0] = str(first.resolve())
    elif mode != "compare":
        import shutil
        program[0] = shutil.which(program[0]) or program[0]
    program = [str(pathlib.Path(p).resolve()) if p.endswith(".jar") else p for p in program]
    if mode == "record":
        pathlib.Path(what).write_text(json.dumps(answers(program), ensure_ascii=False, indent=1), "utf-8")
        print("recorded", len(CASES))
        return 0
    return compare(what, program) if mode == "compare" else measure(int(what), program)


if __name__ == "__main__":
    sys.exit(main())
