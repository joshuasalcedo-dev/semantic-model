#!/usr/bin/env python3
"""Drives `semantic shell` through a real Windows console. Needs: pip install pywinpty

    python shell_windows.py PROGRAM...
"""
import re
import sys
import time

from winpty import PtyProcess

p = PtyProcess.spawn(sys.argv[1:] + ["shell"], dimensions=(40, 180))
screen = ""


def until(text, seconds=20):
    global screen
    end = time.time() + seconds
    while time.time() < end:
        try:
            screen += p.read(4096)
        except EOFError:
            break
        if text in re.sub(r"\x1b\[[0-9;?]*[a-zA-Z]|\s", "", screen):
            return True
    return False


steps = [(None, "semantic>"), ('ident\t "2.5 kg"\r', '"type":"quantity"'), ("columns missing.csv\r", "(exit3)"), ("exit\r", None)]
ok = True
for keys, expected in steps:
    if keys:
        p.write(keys)
    if expected:
        good = until(expected)
        print("ok  " if good else "FAIL", repr(keys), "->", expected)
        ok &= good
time.sleep(1)
print("exited" if not p.isalive() else "STILL RUNNING", p.exitstatus)
sys.exit(0 if ok and not p.isalive() and p.exitstatus == 0 else 1)
