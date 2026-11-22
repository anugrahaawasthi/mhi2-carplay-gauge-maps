#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Run commands on the MHI2 head unit from a laptop and keep a log of every command.

Connection: telnet to MMX over the D-Link USB Ethernet adapter (unit 172.16.250.248,
give the laptop an address in 172.16.250.0/24), or SSH if you have it (--ssh HOST).
The telnet root password depends on your firmware train; this tool does not ship one.
Set C75_PW in the environment or type it when asked. It is never written to the log.

  tools/unit.py c75 check                 runs: sh /fs/sda0/c75cp/c75cp.sh check
  tools/unit.py c75 install
  tools/unit.py run 'ls -l /mnt/app/c75cp'
  tools/unit.py --ssh mib c75 status
Logs go to logs/unit-YYYYMMDD.log (override with --log).
"""
import argparse
import datetime
import getpass
import os
import re
import socket
import subprocess
import sys
import time

IAC, DONT, DO, WONT, WILL, SB, SE = 255, 254, 253, 252, 251, 250, 240
PROMPT = "C75RDY# "


class Telnet:
    def __init__(self, host, port):
        self.s = socket.create_connection((host, port), 8)
        self.s.settimeout(0.5)
        self.buf = b""

    def _feed(self, d):
        out, i, clean = b"", 0, b""
        while i < len(d):
            c = d[i]
            if c == IAC and i + 1 < len(d):
                op = d[i + 1]
                if op in (DO, DONT, WILL, WONT) and i + 2 < len(d):
                    out += bytes([IAC, WONT if op in (DO, DONT) else DONT, d[i + 2]])
                    i += 3
                    continue
                if op == SB:
                    j = d.find(bytes([IAC, SE]), i)
                    i = len(d) if j < 0 else j + 2
                    continue
                i += 2
                continue
            clean += bytes([c])
            i += 1
        if out:
            self.s.sendall(out)
        self.buf += clean

    def until(self, pat, timeout):
        end = time.time() + timeout
        while time.time() < end:
            m = re.search(pat, self.buf)
            if m:
                got, self.buf = self.buf[:m.end()], self.buf[m.end():]
                return got
            try:
                d = self.s.recv(65536)
                if not d:
                    break
                self._feed(d)
            except socket.timeout:
                pass
        raise TimeoutError("no %r from the unit (last output: %r)" % (pat, self.buf[-200:]))

    def send(self, line):
        self.s.sendall(line.encode() + b"\r\n")

    def login(self, user, pw):
        self.until(rb"login: ", 10)
        self.send(user)
        self.until(rb"[Pp]assword:", 10)
        self.send(pw)
        self.until(rb"[#$] ", 15)
        self.send("PS1='%s'; export PS1" % PROMPT)
        self.until(PROMPT.encode(), 10)

    def run(self, cmd, timeout):
        self.send(cmd + "; echo __RC=$?")
        out = self.until(rb"__RC=\d+\r?\n.*?" + PROMPT.encode(), timeout).decode("latin1").replace("\r", "")
        out = out.split("\n", 1)[1] if "\n" in out else out            # drop the echoed command
        rc = int(re.search(r"__RC=(\d+)", out).group(1))
        return re.sub(r"__RC=\d+\n?.*$", "", out, flags=re.S), rc


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--host", default="172.16.250.248")
    ap.add_argument("--port", type=int, default=23)
    ap.add_argument("--user", default="root")
    ap.add_argument("--ssh", help="use ssh with this host alias instead of telnet")
    ap.add_argument("--payload", default="/fs/sda0/c75cp", help="payload folder on the unit")
    ap.add_argument("--timeout", type=int, default=300)
    ap.add_argument("--log", default=os.path.join("logs", "unit-%s.log" % datetime.date.today().strftime("%Y%m%d")))
    ap.add_argument("what", choices=["c75", "run"])
    ap.add_argument("args", nargs="+")
    a = ap.parse_args()
    cmds = ["sh %s/c75cp.sh %s" % (a.payload, " ".join(a.args))] if a.what == "c75" else a.args

    os.makedirs(os.path.dirname(a.log) or ".", exist_ok=True)
    log = open(a.log, "a")
    worst = 0
    tel = None
    if not a.ssh:
        pw = os.environ.get("C75_PW") or getpass.getpass("unit root password: ")
        tel = Telnet(a.host, a.port)
        tel.login(a.user, pw)
    for c in cmds:
        stamp = datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
        if tel:
            out, rc = tel.run(c, a.timeout)
        else:
            p = subprocess.run(["ssh", a.ssh, c], capture_output=True, text=True, timeout=a.timeout)
            out, rc = p.stdout + p.stderr, p.returncode
        block = "### %s %s$ %s\n%s[rc=%d]\n" % (stamp, a.ssh or a.host, c, out, rc)
        log.write(block)
        log.flush()
        sys.stdout.write(out)
        worst = worst or rc
    if tel:
        tel.send("exit")
    return worst


if __name__ == "__main__":
    sys.exit(main())
