#!/usr/bin/env python3
"""redact.py — turn what a real `agy` printed and wrote into the recordings in
this folder. Run by hand after capturing (see README.md); the test suite never
runs it and never calls a real agent.

    python3 redact.py <case> --probe <folder the turns ran under> \
        --stream <name>=<raw stdout file> [--stream …] \
        [--record <name>=<conversation id>] [--record …] [--plan <conversation id>]

Writes <case>.<name>.stream.jsonl / <case>.<name>.record.jsonl
(/ <case>.plan.md) beside this file. One case is redacted as a whole, so an id
is the same number in its streams and its records.

Text substitution on the raw line only — key order, spacing and escaping stay
as agy wrote them:
  1. the probe folder                       -> /home/pervio/probe
  2. agy's data folder, $HOME, the username -> /home/pervio/.gemini/antigravity-cli, /home/pervio, pervio
  3. this computer's host name              -> pervio-host
  4. every UUID                             -> 00000000-0000-4000-8000-0000000000NN, numbered as first seen
  5. the local UTC offset in a time stamp   -> +00:00
  6. the opaque part of a web-search redirect link (…/grounding-api-redirect/<token>) -> REDACTED
One thing is not a plain substitution: a stream sends an answer in pieces, and a
piece can end in the middle of a path ("…](file:///Users/ji" + "m/work/a.txt)").
The pieces of one step are therefore joined, redacted as one text, and cut again
into as many pieces of about the same sizes — those lines are re-written (in
agy's own compact style), every other line is as agy printed it.
Then a leak scan refuses to write a file that still carries the home folder,
the user name, the host name, an e-mail address or a Google token prefix.
"""
import argparse
import os
import re
import socket
import sys

HERE = os.path.dirname(os.path.realpath(__file__))
HOME = os.path.expanduser("~")
USER = os.path.basename(HOME)
AGY_HOME = os.path.join(HOME, ".gemini", "antigravity-cli")
UUID = re.compile(r"[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
OFFSET = re.compile(r"(\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d(?:\.\d+)?)[+-]\d\d:\d\d")
REDIRECT = re.compile(r"(grounding-api-redirect/)[A-Za-z0-9_=-]+")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("case")
    ap.add_argument("--probe", required=True)
    ap.add_argument("--stream", action="append", default=[])
    ap.add_argument("--record", action="append", default=[])
    ap.add_argument("--plan")
    a = ap.parse_args()
    probe = os.path.realpath(a.probe)
    host = socket.gethostname().split(".")[0]
    ids = {}

    def scrub(text):
        for old, new in ((probe, "/home/pervio/probe"), (a.probe.rstrip("/"), "/home/pervio/probe"),
                         (os.path.realpath(AGY_HOME), "/home/pervio/.gemini/antigravity-cli"),
                         (AGY_HOME, "/home/pervio/.gemini/antigravity-cli"),
                         (os.path.realpath(HOME), "/home/pervio"), (HOME, "/home/pervio"),
                         (USER, "pervio")):
            text = text.replace(old, new)
        if host and len(host) > 3:
            text = text.replace(host, "pervio-host")
        text = UUID.sub(lambda m: ids.setdefault(m.group(0), "00000000-0000-4000-8000-%012d" % (len(ids) + 1)), text)
        text = REDIRECT.sub(lambda m: m.group(1) + "REDACTED", text)
        return OFFSET.sub(lambda m: m.group(1) + "+00:00", text)

    def scrub_stream(raw):
        """The stream with each step's text pieces redacted as one text."""
        import json
        lines = raw.split("\n")
        steps = {}                                  # step_index -> [(line number, parsed)]
        for n, line in enumerate(lines):
            try:
                o = json.loads(line)
            except ValueError:
                continue
            s = o.get("step_update") if isinstance(o, dict) else None
            if isinstance(s, dict) and s.get("step_type") == "agent_response" and isinstance(s.get("text_delta"), str):
                steps.setdefault(s.get("step_index"), []).append((n, o))
        for parts in steps.values():
            whole = "".join(o["step_update"]["text_delta"] for _, o in parts)
            clean = scrub(whole)
            if clean == whole:
                continue
            sizes = [len(o["step_update"]["text_delta"]) for _, o in parts]
            at, total = 0, float(sum(sizes)) or 1.0
            for k, (n, o) in enumerate(parts):
                end = len(clean) if k == len(parts) - 1 else min(len(clean), int(round(len(clean) * sum(sizes[:k + 1]) / total)))
                o["step_update"]["text_delta"] = clean[at:end] or " "
                at = end
                lines[n] = json.dumps(o, ensure_ascii=False, separators=(",", ":"))
        return scrub("\n".join(lines))

    jobs = []
    streams = set()
    for spec in a.stream:
        name, src = spec.split("=", 1)
        jobs.append((os.path.join(HERE, "%s.%s.stream.jsonl" % (a.case, name)), src))
        streams.add(jobs[-1][0])
    for spec in a.record:
        name, cid = spec.split("=", 1)
        jobs.append((os.path.join(HERE, "%s.%s.record.jsonl" % (a.case, name)),
                     os.path.join(AGY_HOME, "brain", cid, ".system_generated", "logs", "transcript_full.jsonl")))
    if a.plan:
        jobs.append((os.path.join(HERE, "%s.plan.md" % a.case), os.path.join(AGY_HOME, "brain", a.plan, "implementation_plan.md")))
    out = []
    for dst, src in jobs:
        with open(src, "r", encoding="utf-8") as f:
            raw = f.read()
            out.append((dst, scrub_stream(raw) if dst in streams else scrub(raw)))
    for dst, text in out:
        for bad in (USER, "/Users/", host if len(host) > 3 else "\0", "ya29.", "@gmail", "@google"):
            if bad in text:
                sys.exit("redact: %s still carries %r — nothing written" % (os.path.basename(dst), bad))
        if re.search(r"[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+\.[A-Za-z]{2,}", text):
            sys.exit("redact: %s still carries an e-mail address — nothing written" % os.path.basename(dst))
    for dst, text in out:
        with open(dst, "w", encoding="utf-8") as f:
            f.write(text)
        print("wrote", os.path.basename(dst), len(text))
    print("ids:", len(ids))


if __name__ == "__main__":
    main()
