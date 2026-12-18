#!/usr/bin/env python3
"""Drives `semantic shell` through a real pseudo-terminal: completion, a failing command, Ctrl+D. Python 3 only.

    python3 shell_linux.py PROGRAM...
"""
import fcntl
import os
import pty
import re
import select
import struct
import sys
import termios
import time

pid, fd = pty.fork()
if pid == 0:
    os.environ["TERM"] = "xterm"
    os.execvp(sys.argv[1], sys.argv[1:] + ["shell"])
fcntl.ioctl(fd, termios.TIOCSWINSZ, struct.pack("HHHH", 40, 180, 0, 0))
screen = ""


def until(text, seconds=20):
    global screen
    end = time.time() + seconds
    while time.time() < end:
        if text in re.sub(r"\x1b\[[0-9;?]*[a-zA-Z]|\s", "", screen):
            return True
        if select.select([fd], [], [], 0.2)[0]:
            try:
                screen += os.read(fd, 4096).decode("utf-8", "replace")
            except OSError:
                break
    return False


ok = True
for keys, expected in [(None, "semantic>"), ('ident\t "2.5 kg"\r', '"type":"quantity"'), ("columns missing.csv\r", "(exit3)")]:
    if keys:
        os.write(fd, keys.encode())
    good = until(expected)
    print("ok  " if good else "FAIL", repr(keys), "->", expected)
    ok &= good
time.sleep(0.5)
os.write(fd, b"\x04")
_, status = os.waitpid(pid, 0)
print("exited", os.waitstatus_to_exitcode(status))
sys.exit(0 if ok and status == 0 else 1)
