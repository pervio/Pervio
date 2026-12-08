#!/usr/bin/env python3
"""The Antigravity engine, held to what a real `agy` printed and wrote.

    python3 server/tests/test_antigravity.py          # zero cost, zero network

server/tests/antigravity/ holds recordings of agy 1.5.25 on a signed-in computer
(2026-12-07): what it printed for a turn (*.stream.jsonl) and the record of the
conversation it left on disk (*.record.jsonl), with the home folder's name and
the ids taken out (redact.py there says how). This suite never runs an agent:
it rebuilds agy's store from the recordings inside a throwaway $HOME and drives
the SHIPPING code with it —

  * pervio-antigravity-stream — the live channel: agy's events said in Claude's;
  * _pervio_agy.py            — what Pervio knows of agy's names and store;
  * pervio-sessions           — lists, history, search, context, tool detail,
                                delete, for --backend antigravity;
  * _pervio_lib.models_menu   — the model menu.

pervio-chat's own part (the launch flags, the plumbing) is in test_chat.py's
"antigravity engine" section, against the shim.
"""
import glob
import importlib.machinery
import importlib.util
import json
import os
import shutil
import sqlite3
import stat
import subprocess
import sys
import tempfile

HERE = os.path.dirname(os.path.realpath(__file__))
BIN = os.path.realpath(os.path.join(HERE, "..", "bin"))
AGS = os.path.join(BIN, "pervio-antigravity-stream")
SESSIONS = os.path.join(BIN, "pervio-sessions")
ORCH = os.path.join(BIN, "pervio-orchestrate")
REC = os.path.join(HERE, "antigravity")

results = []


def check(name, cond, detail=""):
    results.append(bool(cond))
    print(("PASS " if cond else "FAIL ") + name + (("  [" + str(detail)[:300] + "]") if (detail and not cond) else ""))


# ---------- the store, rebuilt from the recordings ----------
CASES = ["text", "tools", "exit1", "denied", "plan", "subagent", "errors"]


def case_id(case, n=1):
    """A recording numbers its ids from 1; here each case gets its own block."""
    return "%08d-0000-4000-8000-%012d" % (CASES.index(case) + 1, n)


def localize(text, case, home):
    """A recording's text as it would be on THIS computer: its made-up home
    folder is the throwaway one, its ids this case's own."""
    k = CASES.index(case) + 1
    text = text.replace("00000000-0000-4000-8000-", "%08d-0000-4000-8000-" % k)
    return text.replace("/home/pervio", home)


def recording(case, name, kind, home):
    with open(os.path.join(REC, "%s.%s.%s.jsonl" % (case, name, kind)), encoding="utf-8") as f:
        return localize(f.read(), case, home)


def agy_home(home):
    return os.path.join(home, ".gemini", "antigravity-cli")


def put_record(home, cid, text):
    d = os.path.join(agy_home(home), "brain", cid, ".system_generated", "logs")
    os.makedirs(d, exist_ok=True)
    with open(os.path.join(d, "transcript_full.jsonl"), "w", encoding="utf-8") as f:
        f.write(text)
    # agy's working copy of the conversation: its being there is what makes it one agy has
    os.makedirs(os.path.join(agy_home(home), "conversations"), exist_ok=True)
    with open(os.path.join(agy_home(home), "conversations", cid + ".db"), "w") as f:
        f.write("stand-in for agy's working copy\n")


SCHEMA = ("create table conversation_summaries (conversation_id text primary key, title text, preview text, "
          "step_count integer, last_modified_time text, workspace_uris text, status text, source text, project_id text, "
          "agent_name text, parent_conversation_id text, nesting_depth integer, battle_id text, winning_conversation_id text, "
          "not_fully_idle integer, killed integer, last_user_input_time text, last_user_input_step_index integer, "
          "app_data_dir text, raw_summary blob, group_id text)")


def index_row(home, cid, preview, dirs, when, parent="", depth=0, steps=5):
    db = os.path.join(agy_home(home), "conversation_summaries.db")
    c = sqlite3.connect(db)
    c.execute("pragma journal_mode=wal")            # as agy keeps it
    c.execute(SCHEMA.replace("create table", "create table if not exists"))
    c.execute("insert or replace into conversation_summaries (conversation_id, preview, step_count, last_modified_time, "
              "workspace_uris, status, parent_conversation_id, nesting_depth, killed) values (?,?,?,?,?,?,?,?,0)",
              (cid, preview, steps, when, json.dumps(["file://" + d for d in sorted(dirs)]), "CASCADE_RUN_STATUS_IDLE", parent, depth))
    c.commit()
    c.execute("pragma wal_checkpoint(truncate)")
    c.close()
    # With no agy running its index has no -wal and no -shm beside it (seen). Apple's
    # SQLite keeps them after the last close, so they are taken away by hand.
    for side in ("-wal", "-shm"):
        try:
            os.remove(db + side)
        except OSError:
            pass


def build_store(home):
    """agy's store as the recorded turns left it, under `home`."""
    proj = os.path.join(home, "probe", "proj")
    os.makedirs(proj, exist_ok=True)
    os.makedirs(os.path.join(agy_home(home)), exist_ok=True)
    stamp = 10
    for case in ("text", "tools", "exit1", "denied", "plan", "subagent"):
        cid = case_id(case)
        put_record(home, cid, recording(case, "main", "record", home))
        first = json.loads(recording(case, "main", "record", home).split("\n")[0])
        words = first["content"].split("<USER_REQUEST>\n")[1].split("\n</USER_REQUEST>")[0]
        stamp += 1
        index_row(home, cid, words[:80], [proj], "2026-12-07 14:%02d:58.6975+00:00" % stamp)
    # the sub-agent's own conversation: indexed like any other, with a parent
    sub = case_id("subagent", 2)
    put_record(home, sub, recording("subagent", "sub", "record", home))
    index_row(home, sub, "", [proj], "2026-12-07 14:31:34.5+00:00", parent=case_id("subagent"), depth=1)
    with open(os.path.join(REC, "plan.plan.md"), encoding="utf-8") as f:
        plan = localize(f.read(), "plan", home)
    with open(os.path.join(agy_home(home), "brain", case_id("plan"), "implementation_plan.md"), "w", encoding="utf-8") as f:
        f.write(plan)
    return proj, plan


def translate(text, home, store=True):
    env = dict(os.environ, HOME=home, PERVIO_AGY_HOME=agy_home(home) if store else os.path.join(home, "no-store"))
    p = subprocess.run([sys.executable, AGS], input=text, capture_output=True, text=True, timeout=60, env=env)
    out = []
    for line in p.stdout.splitlines():
        try:
            out.append(json.loads(line))
        except ValueError:
            out.append({"NOT JSON": line})
    return p.returncode, out


def uses(objs):
    return [b for o in objs if o.get("type") == "assistant" for b in o["message"]["content"] if b.get("type") == "tool_use"]


def answers(objs):
    return [b for o in objs if o.get("type") == "user" for b in o["message"]["content"] if b.get("type") == "tool_result"]


def deltas(objs, kind="text_delta"):
    key = "text" if kind == "text_delta" else "thinking"
    return [o["event"]["delta"][key] for o in objs
            if o.get("type") == "stream_event" and o["event"]["delta"].get("type") == kind]


def result_of(objs):
    r = [o for o in objs if o.get("type") == "result"]
    return r[0] if len(r) == 1 else {}


def sh(home, *args, **env):
    e = dict(os.environ, HOME=home)
    e.pop("PERVIO_AGY_HOME", None)
    e.update(env)
    p = subprocess.run([sys.executable, SESSIONS] + list(args), env=e, capture_output=True, text=True, timeout=60)
    try:
        return json.loads(p.stdout), p
    except ValueError:
        return None, p


home = os.path.realpath(tempfile.mkdtemp(prefix="agy_", dir="/tmp"))
proj, PLAN = build_store(home)

# ====================================================================
print("=== the live channel: a real turn's events, said in Claude's ===")
rc, o = translate(recording("text", "first", "stream", home), home)
res = result_of(o)
check("T1 a plain answer: init carries the conversation's id as session_id, the text arrives, ONE result closes the turn",
      rc == 0 and o[0].get("type") == "system" and o[0].get("subtype") == "init" and o[0].get("session_id") == case_id("text")
      and "".join(deltas(o)) == "hello from agy\n" and res.get("result") == "hello from agy" and res.get("is_error") is False
      and res.get("session_id") == case_id("text"), o[-1])
think = deltas(o, "thinking_delta")
check("T1a the six times the model service refused before it answered (100 silent seconds, live) are each a line of thinking text, "
      "with the reason read from agy's record",
      len(think) == 6 and all("No capacity available for model" in t and "trying again" in t for t in think)
      and "attempt 1" in think[0] and "attempt 6" in think[5] and all(len(t) < 260 for t in think), think[:1])
check("T1b nothing in agy's own vocabulary is left on the channel", not any("event" in x and "type" not in x for x in o), o)
check("T1c the result's usage is in Claude's names", res.get("usage") == {"input_tokens": 9914, "output_tokens": 34,
      "cache_read_input_tokens": 0, "cache_creation_input_tokens": 0} and res.get("num_turns") == 1, res)
rc, o2 = translate(recording("text", "first", "stream", home), home, store=False)
think = deltas(o2, "thinking_delta")
check("T1d with no record to read the wait is still said, without a reason it does not have",
      rc == 0 and len(think) == 6 and "model service returned an error (1 so far" in think[0] and "(6 so far" in think[5]
      and result_of(o2).get("result") == "hello from agy", think[:1])

rc, o = translate(recording("tools", "main", "stream", home), home)
u, a, res = uses(o), answers(o), result_of(o)
check("T2 a turn with tools: each is a row under the name the phone draws, in order",
      [b["name"] for b in u] == ["TodoWrite", "Read", "TodoWrite", "Bash", "TodoWrite", "Write", "TodoWrite", "Edit",
                                 "TodoWrite", "Bash", "TodoWrite"], [b["name"] for b in u])
check("T2a a row's id is agy's step number (the record on disk has the same number — see R3)",
      [b["id"] for b in u] == ["agy-3", "agy-4", "agy-6", "agy-7", "agy-9", "agy-10", "agy-12", "agy-13", "agy-15", "agy-16", "agy-18"],
      [b["id"] for b in u])
check("T2b every row is said once and answered once", sorted(b["tool_use_id"] for b in a) == sorted(b["id"] for b in u)
      and len(a) == len(u), (len(u), len(a)))
by = {b["id"]: b for b in u}
ans = {b["tool_use_id"]: b for b in a}
check("T2c the fields the rows read are there under agy's capitalised names: Path → file_path, CommandLine → command",
      by["agy-4"]["input"].get("file_path") == os.path.join(proj, "notes.txt")
      and by["agy-7"]["input"].get("command") == "ls -la ."
      and by["agy-10"]["input"].get("file_path") == os.path.join(proj, "out.txt")
      and by["agy-13"]["input"].get("file_path") == os.path.join(proj, "out.txt"), by["agy-4"])
check("T2d a command's output is unwrapped from agy's frame (\"Command exited with code 0. … Command output:\") and its \\r\\n",
      ans["agy-7"]["content"].startswith("total 8\n") and "\r" not in ans["agy-7"]["content"]
      and "Command exited" not in ans["agy-7"]["content"] and ans["agy-16"]["content"] == "./notes.txt:2:bravo\n"
      and not ans["agy-7"].get("is_error"), ans["agy-7"])
todos = by["agy-3"]["input"].get("todos") or []
check("T2e agy's step list is the todo list the phone knows: titles kept, done → completed",
      [t["status"] for t in todos] == ["in_progress", "pending", "pending", "pending", "pending"]
      and todos[0]["content"] == "Read notes.txt"
      and [t["status"] for t in by["agy-18"]["input"]["todos"]] == ["completed"] * 5, todos)
whole = "".join(deltas(o))
check("T2f what the turn ANSWERED is its last step's text, not the narration of every step joined (agy's `response`)",
      res.get("result", "").startswith("The second line of [notes.txt]") and "next I will" not in res["result"]
      and "next I will run `ls -la .`" in whole and res.get("is_error") is False, res.get("result", "")[:120])
check("T2g the text itself is whole: every step's words reach the channel, a blank line apart only where no tool row is between",
      whole.count("next I will") == 4 and "\n\n" not in whole, whole[:200])

rc, o = translate(recording("exit1", "main", "stream", home), home)
ans = {b["tool_use_id"]: b for b in answers(o)}
bad = [b for b in answers(o) if b.get("is_error")]
check("T3 a command that exits non-zero is a failed row with its output and the code, as in Claude's Bash",
      len(bad) == 1 and bad[0]["content"] == "cat: nosuchfile.txt: No such file or directory\nExit code 1"
      and result_of(o).get("result") == "done", bad)

rc, o = translate(recording("denied", "main", "stream", home), home)
res = result_of(o)
check("T4 a command agy refused because a headless run cannot ask: the row ends as a failure (state ERROR — it never reaches DONE)",
      rc == 0 and [bool(b.get("is_error")) for b in answers(o)] == [False, False, False, True]
      and "permission check failed" in answers(o)[-1]["content"], answers(o)[-1])
check("T4a … and the turn, which agy ends there with an EMPTY answer and exit 0, is an error that says what was refused and what to do",
      res.get("is_error") is True and res.get("subtype") == "error" and "Bash (command)" in res.get("result", "")
      and "no way to ask" in res["result"] and "run everything" in res["result"] and "permissions.allow" in res["result"], res)

rc, o = translate(recording("plan", "main", "stream", home), home)
u = uses(o)
check("T5 plan mode: the plan agy wrote to a file of its own goes on the channel as the plan tool the phone's sheet opens from — "
      "the file's whole text, not a Write row for a path the phone cannot open",
      [b["name"] for b in u] == ["ExitPlanMode"] and u[0]["input"].get("plan") == PLAN and u[0]["id"] == "agy-7"
      and len(answers(o)) == 1 and result_of(o).get("is_error") is False, u)
os.rename(os.path.join(agy_home(home), "brain", case_id("plan"), "implementation_plan.md"),
          os.path.join(agy_home(home), "brain", case_id("plan"), "implementation_plan.md.away"))
rc, o = translate(recording("plan", "main", "stream", home), home)
u = uses(o)
check("T5a a plan file that cannot be read is shown as the Write it was — one row, answered once, nothing invented",
      [b["name"] for b in u] == ["Write"] and u[0]["input"].get("file_path", "").endswith("/implementation_plan.md")
      and len(answers(o)) == 1, u)
os.rename(os.path.join(agy_home(home), "brain", case_id("plan"), "implementation_plan.md.away"),
          os.path.join(agy_home(home), "brain", case_id("plan"), "implementation_plan.md"))

rc, o = translate(recording("subagent", "main", "stream", home), home)
u = uses(o)
kinds = [(x.get("subtype") if x.get("type") == "system" else x.get("type")) for x in o]
task = [x for x in o if x.get("subtype") == "task_started"]
done = [x for x in o if x.get("subtype") == "task_notification"]
check("T6 a sub-agent: a Task row, and the words Claude Code uses for a sub-agent the turn waits for",
      [b["name"] for b in u] == ["WebSearch", "Task"] and u[1]["input"].get("description") == "File Reader"
      and u[1]["input"].get("subagent_type") == "research" and "report its first line" in u[1]["input"].get("prompt", "")
      and len(task) == 1 and task[0].get("task_id") == "agy-6-0" and task[0].get("is_backgrounded") is False
      and task[0].get("description") == "File Reader" and task[0].get("subagent_type") == "research", (u, task))
check("T6a its task closes when its report arrives — which sub-agent reported, and what it said, read from the record",
      len(done) == 1 and done[0].get("task_id") == "agy-6-0" and done[0].get("status") == "completed"
      and done[0].get("summary", "").endswith("notes.txt is: alpha")
      and kinds.index("task_notification") < len(kinds) - 1 - kinds[::-1].index("stream_event"), done)
txt = deltas(o)
check("T6b two answers with no tool row between them are a blank line apart, as they are when the conversation is reloaded",
      "".join(txt).count("\n\nThe subagent reported") == 1 and result_of(o).get("result", "").startswith("The subagent reported"),
      "".join(txt)[-200:])
rc, o = translate(recording("subagent", "main", "stream", home), home, store=False)
done = [x for x in o if x.get("subtype") == "task_notification"]
check("T6c with no record to say who reported, the task is still closed — with the turn, as stopped, never left running",
      len(done) == 1 and done[0].get("status") == "stopped" and o.index(done[0]) < o.index(result_of(o)), done)

rc, o = translate(recording("text", "resumed", "stream", home), home)
res = result_of(o)
check("T7 a resumed conversation: the model named in init is passed on, a notice step is not shown, and the turn's time is "
      "measured here (agy said 588.97 s — it counts from when the conversation was made)",
      o[0].get("model") == "gemini-4-hydrogen-low" and res.get("result") == "hello from agy"
      and isinstance(res.get("duration_ms"), int) and res["duration_ms"] < 60000 and res.get("num_turns") == 2
      and not any("event" in x and "type" not in x for x in o), res)

rc, o = translate(recording("errors", "model", "stream", home), home)
res = result_of(o)
check("T8 a model agy does not have: an error result with agy's own words and its list of the ones it has",
      rc == 0 and len(o) == 1 and res.get("is_error") is True and "invalid model selection" in res.get("result", "")
      and "Available models:" in res["result"] and res.get("status") == "ERROR", res)
rc, o = translate(recording("errors", "conversation", "stream", home), home)
check("T8a a conversation agy does not have: an error result that says so",
      result_of(o).get("is_error") is True and "not found" in result_of(o).get("result", ""), o)

# ====================================================================
print("=== _pervio_agy: agy's names and store ===")
sys.dont_write_bytecode = True
os.environ["PERVIO_AGY_HOME"] = agy_home(home)
loader = importlib.machinery.SourceFileLoader("_pervio_agy", os.path.join(BIN, "_pervio_agy.py"))
agy = importlib.util.module_from_spec(importlib.util.spec_from_loader("_pervio_agy", loader))
loader.exec_module(agy)
del os.environ["PERVIO_AGY_HOME"]

wrapped = ("<USER_REQUEST>\nfix the bug\nin two lines\n</USER_REQUEST>\n<ADDITIONAL_METADATA>\nThe current local time is: "
           "2026-12-07T22:18:49+00:00.\n</ADDITIONAL_METADATA>\n<USER_SETTINGS_CHANGE>\nThe user changed setting…\n</USER_SETTINGS_CHANGE>")
check("M1 the person's words out of agy's wrapping; plan mode's \"/plan \" in front of them is agy's, not theirs",
      agy.user_text(wrapped) == "fix the bug\nin two lines"
      and agy.user_text("<USER_REQUEST>\n/plan add a test\n</USER_REQUEST>\n<ADDITIONAL_METADATA>\n/plan is a [Slash Command]…") == "add a test"
      and agy.user_text("plain words") == "plain words" and agy.user_text(None) == "",
      agy.user_text(wrapped))
check("M2 a command's output: the frame taken off, \\r\\n made \\n, \"No output\" is none, a non-zero code is a failure that says its code",
      agy.clean_output("run_command", "Command exited with code 0.\n\nCommand output:\n42\r\n") == ("42\n", False)
      and agy.clean_output("run_command", "Command exited with code 0.\n\nNo output from the command.") == ("", False)
      and agy.clean_output("run_command", "Duration: 1m30s\nCommand exited with code 0.\n\nCommand output:\nfinished-sleeping\n") == ("finished-sleeping\n", False)
      and agy.clean_output("run_command", "Command exited with code 2.\n\nNo output from the command.") == ("Exit code 2", True)
      and agy.clean_output("read_file", "3 lines, 20 bytes") == ("3 lines, 20 bytes", False)
      and agy.clean_output("run_command", "something else") == ("something else", False)
      and agy.clean_output("search_web", None) == ("", False), agy.clean_output("run_command", "Command exited with code 2.\n\nNo output from the command."))
db = os.path.join(agy_home(home), "conversation_summaries.db")
bare = not os.path.exists(db + "-wal") and not os.path.exists(db + "-shm")
rows = agy.summaries()
check("M3 the index is read as agy leaves it when none is running — in WAL mode with its -wal and -shm files gone",
      bare and len(rows) == 7, (bare, len(rows), os.listdir(agy_home(home))))
# What a plain read-only open makes of that state is the SQLite build's own business: macOS's refuses it ("unable
# to open database file", which is why summaries() has a second way in); another may make the side files itself and
# read. Tried on a copy so the store stays as it was built, and said, not required — the check above holds either way.
probe = tempfile.mkdtemp(prefix="pervio-agy-ro-")
shutil.copy(db, os.path.join(probe, "index.db"))
try:
    c = sqlite3.connect("file:%s?mode=ro" % os.path.join(probe, "index.db"), uri=True)
    c.execute("select count(*) from conversation_summaries").fetchone()
    c.close()
    print("     (a plain read-only open of that state is allowed by this SQLite, %s)" % sqlite3.sqlite_version)
except sqlite3.Error as e:
    print("     (a plain read-only open of that state is refused by this SQLite, %s: %s)" % (sqlite3.sqlite_version, e))
shutil.rmtree(probe, ignore_errors=True)
one = next((r for r in rows if r["id"] == case_id("tools")), {})
check("M3a a row: its folders as paths, its time as seconds (2026-12-07 14:12:58 UTC), a sub-agent's parent and depth",
      one.get("dirs") == [proj] and one.get("modified") == 1796652778
      and next(r for r in rows if r["id"] == case_id("subagent", 2))["parent"] == case_id("subagent")
      and next(r for r in rows if r["id"] == case_id("subagent", 2))["depth"] == 1, one)
SHARED = os.path.join(HERE, "..", "..", "ios", "Tests", "Store", "AntigravityFamiliesCases.json")
with open(SHARED, encoding="utf-8") as f:
    shared = json.load(f)
fam = agy.families(shared["rows"])
check("M5 a model agy lists once per effort is one model with those efforts — and the cases both apps are tested against "
      "(ios/Tests/Store/AntigravityFamiliesCases.json) carry exactly what this makes of their rows",
      fam == shared["families"] and [f["key"] for f in fam] == ["gemini-4-neon", "gemini-4-carbon", "gemini-pro-orchestrator-neon",
                                                                 "gemini-pro-orchestrator", "claude-opus-5-5"]
      and [e["level"] for e in fam[0]["efforts"]] == ["low", "medium", "high", "xhigh"] and fam[0]["first"] == "high"
      and fam[2] == {"key": "gemini-pro-orchestrator-neon", "name": "Orchestrator (Neon)", "first": "", "efforts": []}, fam)
every = sorted(e["id"] for f in fam for e in f["efforts"]) + sorted(f["key"] for f in fam if not f["efforts"])
check("M5a every row is still there under the id agy printed, once", sorted(every) == sorted(r["id"] for r in shared["rows"]), every)
odd = agy.families([
    {"id": "alpha-fast", "note": "Alpha (High)"},                  # the label names an effort the id does not end in
    {"id": "beta-high", "note": "Beta (High)"}, {"id": "beta", "note": "Beta"},        # the family's id is itself a row
    {"id": "gamma-low", "note": "Gamma (Low)"}, {"id": "gamma-low", "note": "Gamma (Low)"},   # the same effort twice
    {"id": "delta-low", "note": "Delta (Low)"}, {"id": "delta-high", "note": "Delta Two (High)"},   # one id stem, two names
    {"id": "", "note": "nothing"}, "not a row", {"id": "epsilon-max", "note": "Epsilon (MAX)"}, {"note": "no id"},
])
check("M5b a row is grouped only when its id AND its label both say so; anything else stays a row of its own, as agy printed it",
      [(f["key"], [e["level"] for e in f["efforts"]]) for f in odd] == [
          ("alpha-fast", []), ("beta-high", []), ("beta", []), ("gamma", ["low"]), ("gamma-low", []),
          ("delta", ["low"]), ("delta-high", []), ("epsilon", ["max"])] and agy.families([]) == [], odd)
check("M4 a plan path is agy's own plan file and nothing else",
      agy.is_plan_path("/h/.gemini/antigravity-cli/brain/abc/implementation_plan.md")
      and not agy.is_plan_path("/h/project/implementation_plan.md") and not agy.is_plan_path("/h/brain/x/notes.md")
      and not agy.is_plan_path(None), "")

# ====================================================================
print("=== pervio-sessions --backend antigravity: the same conversations, reloaded ===")
rows, p = sh(home, "list", "--dir", proj)
ids = {r["id"] for r in rows or []}
check("R1 list: the six conversations of this folder, each marked antigravity; the sub-agent's own conversation is not a row",
      p.returncode == 0 and ids == {case_id(c) for c in ("text", "tools", "exit1", "denied", "plan", "subagent")}
      and all(r["backend"] == "antigravity" for r in rows), (p.stderr[-200:], rows))
prev = {r["id"]: r["preview"] for r in rows or []}
check("R1a a row's title is the person's first words — no wrapping, no \"/plan \"",
      prev.get(case_id("text")) == "Reply with exactly these words and nothing else: hello from agy"
      and prev.get(case_id("plan"), "").startswith("Create a file named plan-made.txt")
      and all("<USER_REQUEST>" not in v for v in prev.values()), prev)
check("R1b a row's time is the index's (UTC), its size the record's",
      next(r for r in rows if r["id"] == case_id("tools"))["modified"] == 1796652778
      and all(r["bytes"] > 0 for r in rows), rows[0])

turns, p = sh(home, "transcript", "--dir", proj, "--session", case_id("tools"), "--backend", "antigravity")
turns = turns if isinstance(turns, list) else (turns or {}).get("turns", [])
blocks = turns[1]["blocks"] if len(turns) > 1 else []
tool_blocks = [b for b in blocks if b["t"] == "tool"]
rc, live = translate(recording("tools", "main", "stream", home), home)
check("R2 history: one user turn and ONE assistant turn folded from agy's seven model requests, blocks in the order things happened",
      [t["role"] for t in turns] == ["user", "assistant"] and turns[0]["text"].startswith("Do these steps in order.")
      and [b["t"] for b in blocks[:4]] == ["thinking", "tool", "tool", "text"]
      and blocks[2]["v"] == "Read  .../proj/notes.txt" and blocks[2].get("filePath") == os.path.join(proj, "notes.txt"),
      [(b["t"], b["v"][:30]) for b in blocks[:5]])
check("R3 a tool row has the SAME id reloaded as it had live, and the same name — so the phone asks for a row's detail the same way",
      [(b["id"], b["name"]) for b in tool_blocks] == [(b["id"], b["name"]) for b in uses(live)] and len(tool_blocks) == 11,
      ([b["id"] for b in tool_blocks], [b["id"] for b in uses(live)]))

def detail(case, tid, d=None):
    out, _p = sh(home, "tool-detail", "--dir", d or proj, "--session", case_id(case), "--tool-id", tid)
    return out
check("R4 a row's detail comes from agy's record, which keeps what the live stream leaves out: what a write wrote, what an edit replaced",
      detail("tools", "agy-10") == {"content": "delta"} and detail("tools", "agy-13") == {"oldString": "delta", "newString": "echo"}
      and detail("tools", "agy-7") == {"command": "ls -la ."} and detail("tools", "agy-4") == {}
      and detail("tools", "agy-999") == {}, (detail("tools", "agy-10"), detail("tools", "agy-13")))
check("R4a … and only for a conversation of the folder asked about", detail("tools", "agy-10", d=home) == {}, detail("tools", "agy-10", d=home))

turns, p = sh(home, "transcript", "--dir", proj, "--session", case_id("plan"), "--backend", "antigravity")
turns = turns if isinstance(turns, list) else (turns or {}).get("turns", [])
pb = [b for t in turns for b in t["blocks"] if b["t"] == "tool"]
check("R5 a reloaded plan is the plan row the phone's sheet reopens from, and its detail is the plan's text",
      len(pb) == 1 and pb[0]["name"] == "ExitPlanMode" and pb[0]["v"] == "Plan ready · tap to review" and pb[0]["id"] == "agy-7"
      and detail("plan", "agy-7") == {"content": PLAN} and turns[0]["text"].startswith("Create a file named"), pb)

turns, p = sh(home, "transcript", "--dir", proj, "--session", case_id("denied"), "--backend", "antigravity")
turns = turns if isinstance(turns, list) else (turns or {}).get("turns", [])
check("R6 a turn agy ended on a refusal keeps a line saying so — reloaded, it is not four tool rows and silence",
      len(turns) == 2 and turns[1]["blocks"][-1]["t"] == "text" and "Antigravity stopped here" in turns[1]["blocks"][-1]["v"]
      and "permission check failed for unsandboxed" in turns[1]["text"] and len(turns[1]["tools"]) == 4, turns[-1]["blocks"][-1:])

turns, p = sh(home, "transcript", "--dir", proj, "--session", case_id("text"), "--backend", "antigravity")
turns = turns if isinstance(turns, list) else (turns or {}).get("turns", [])
check("R7 two turns of one conversation: agy's retry rows and its notices to itself are not turns",
      [(t["role"], t["text"]) for t in turns] == [
          ("user", "Reply with exactly these words and nothing else: hello from agy"), ("assistant", "hello from agy"),
          ("user", "What exact words did I ask you to reply with before? Answer in five words or fewer."), ("assistant", "hello from agy")],
      [(t["role"], t["text"][:40]) for t in turns])

turns, p = sh(home, "transcript", "--dir", proj, "--session", case_id("subagent"), "--backend", "antigravity")
turns = turns if isinstance(turns, list) else (turns or {}).get("turns", [])
check("R8 a sub-agent is a Task row named by its role; its report (a notice in the record) is not shown as anybody's words",
      [b["v"] for t in turns for b in t["blocks"] if b["t"] == "tool"] == ["WebSearch  example domain iana", "Task  File Reader"]
      and turns[1]["text"].count("The subagent reported") == 1 and "SYSTEM_MESSAGE" not in json.dumps(turns), turns[-1]["text"][:200])
for name, d, sid in (("another folder", home, case_id("text")), ("a sub-agent's own conversation", proj, case_id("subagent", 2)),
                     ("an id that is not one", proj, "../../etc/passwd")):
    turns, p = sh(home, "transcript", "--dir", d, "--session", sid, "--backend", "antigravity")
    turns = turns if isinstance(turns, list) else (turns or {}).get("turns", None)
    check("R9 history is bound to its folder: asked through %s it is empty" % name, turns == [] and p.returncode == 0, (turns, p.stderr[-200:]))

ctx, p = sh(home, "context", "--dir", proj, "--session", case_id("tools"), "--backend", "antigravity")
check("R10 context: the last model request's input plus its cached input (2565 + 9024), and the model that answered",
      ctx == {"used": 11589, "model": "gemini-4-neon-high"}, ctx)
ctx, p = sh(home, "context", "--dir", home, "--session", case_id("tools"), "--backend", "antigravity")
check("R10a … nothing for another folder", ctx == {"used": 0, "model": ""}, ctx)

hits, p = sh(home, "search", "--query", "HELLO FROM agy")
check("R11 search finds the conversation by what was said, with its folder and engine",
      [(h["backend"], h["id"], h["project"]) for h in hits or []] == [("antigravity", case_id("text"), proj)]
      and "hello from agy" in hits[0]["snippet"] and hits[0]["preview"].startswith("Reply with exactly"), hits)
hits, p = sh(home, "search", "--query", "Sequential execution mandated")
hits2, p = sh(home, "search", "--query", "The current local time is")
check("R11a … and not by the model's thinking, nor by what agy wrapped around the person's words", hits == [] and hits2 == [], (hits, hits2))

prj, p = sh(home, "projects")
mine = [r for r in prj or [] if r["path"] == proj]
check("R12 the folder is a project because Antigravity worked in it, counted once, six conversations",
      len(mine) == 1 and mine[0]["sessions"] == 6 and mine[0]["modified"] >= 1796652778, prj)

# --- which folder a conversation belongs to ---
uploads = os.path.join(home, ".pervio", "uploads")
handed = os.path.join(home, "handed over")
second = os.path.join(home, "second")
for d in (uploads, handed, second):
    os.makedirs(d, exist_ok=True)
ours = "aaaaaaaa-0000-4000-8000-000000000001"       # started from the phone: uploads + a folder handed over
theirs = "bbbbbbbb-0000-4000-8000-000000000001"     # started in a terminal with --add-dir: nobody says which is which
for cid in (ours, theirs):
    put_record(home, cid, recording("text", "main", "record", home))
index_row(home, ours, "x", [uploads, handed, proj], "2026-12-07 15:00:00+00:00")
index_row(home, theirs, "x", [second, proj], "2026-12-07 15:01:00+00:00")
os.makedirs(os.path.join(home, ".pervio", "chat"), exist_ok=True)
with open(os.path.join(home, ".pervio", "chat", "meta.json"), "w") as f:
    json.dump({"meta": {ours: {"dirs": [handed]}}}, f)
def listed(d):
    rows, _p = sh(home, "list", "--dir", d)
    return {r["id"] for r in rows or [] if r["backend"] == "antigravity"}
check("R13 agy records every folder a conversation was given, sorted, and not which it was started in. A conversation started "
      "from the phone is in its project — not in Pervio's uploads folder, nor in a folder the person handed it",
      ours in listed(proj) and ours not in listed(handed) and ours not in listed(uploads), (listed(handed), listed(uploads)))
prj, p = sh(home, "projects")
paths = {r["path"] for r in prj or []}
check("R13a … and neither of those two becomes a project", uploads not in paths and handed not in paths and proj in paths, paths)
check("R13b one started elsewhere with two folders is in both — nothing says otherwise", theirs in listed(proj) and theirs in listed(second),
      (listed(second),))

# --- delete ---
fake = os.path.join(home, "fake-agy")
with open(fake, "w") as f:
    f.write('''#!/usr/bin/env python3
# What `agy conversations clean --yes <id>…` was seen to do: drop the index rows and the
# working copies, leave the readable records, exit 0 whether or not an id was found.
import os, sqlite3, sys
a = sys.argv[1:]
open(os.environ["FAKE_AGY_LOG"], "a").write(" ".join(a) + "\\n")
if a[:1] == ["models"]:
    if os.environ.get("FAKE_AGY_SIGNED_OUT"):
        sys.stderr.write("Fetching available models...\\nError: Please sign in to view available models.\\n"); sys.exit(0)
    sys.stderr.write("Fetching available models...\\n")
    sys.stdout.write("gemini-4-neon-high\\tGemini 4 Neon (High)\\ngemini-4-neon-low\\tGemini 4 Neon (Low)\\nclaude-opus-5-5-high\\tClaude Opus 5.5 (High)\\n")
    sys.exit(0)
if a[:3] == ["conversations", "clean", "--yes"] and not os.environ.get("FAKE_AGY_DEAF"):
    root = os.path.join(os.environ["HOME"], ".gemini", "antigravity-cli")
    # …and given several ids of which one is unknown, it removes none (seen).
    for cid in a[3:]:
        if not os.path.isfile(os.path.join(root, "conversations", cid + ".db")):
            print('Error: conversation "%s" not found' % cid); sys.exit(0)
    c = sqlite3.connect(os.path.join(root, "conversation_summaries.db"))
    for cid in a[3:]:
        os.remove(os.path.join(root, "conversations", cid + ".db"))
        if not os.environ.get("FAKE_AGY_KEEPS_ROW"):
            c.execute("delete from conversation_summaries where conversation_id=?", (cid,))
    c.commit(); c.close()
''')
os.chmod(fake, 0o755)
log = os.path.join(home, "fake-agy.log")
E = {"PERVIO_AGY_BIN": fake, "FAKE_AGY_LOG": log}
out, p = sh(home, "delete", "--dir", home, "--session", case_id("subagent"), "--backend", "antigravity", **E)
check("R14 delete is bound to its folder: through another one it is a not-found and nothing is touched",
      out == {"deleted": False, "reason": "not-found"} and p.returncode == 0 and case_id("subagent") in listed(proj), (out, p.stderr))
out, p = sh(home, "delete", "--dir", proj, "--session", "../x", "--backend", "antigravity", **E)
check("R14a an id that is not one is rejected", out == {"deleted": False, "reason": "rejected"} and p.returncode == 1, (out, p.returncode))
out, p = sh(home, "delete", "--dir", proj, "--session", case_id("subagent"), "--backend", "antigravity", **dict(E, FAKE_AGY_DEAF="1"))
check("R14b when agy does not take it out, the answer is failed and the record is still there (agy exits 0 either way: the index is what is believed)",
      out == {"deleted": False, "reason": "failed"} and p.returncode == 1
      and os.path.isdir(os.path.join(agy_home(home), "brain", case_id("subagent"))), (out, p.stderr))
out, p = sh(home, "pin", "--dir", proj, "--session", case_id("subagent"))
out, p = sh(home, "delete", "--dir", proj, "--session", case_id("subagent"), "--backend", "antigravity", **E)
check("R14c a pinned conversation is not deleted unless forced", out == {"deleted": False, "reason": "pinned"} and p.returncode == 1, (out, p.stderr))
out, p = sh(home, "delete", "--dir", proj, "--session", case_id("subagent"), "--backend", "antigravity", "--force", **E)
said = open(log).read().strip().split("\n")[-2:]
check("R14d delete: through agy's own command — the conversation, then the sub-agent it started, each its own command (given two ids of "
      "which one is unknown a real agy removes neither) — and the readable records agy leaves behind go too",
      out == {"deleted": True, "reason": "removed"} and p.returncode == 0
      and said == ["conversations clean --yes %s" % case_id("subagent"), "conversations clean --yes %s" % case_id("subagent", 2)]
      and not os.path.exists(os.path.join(agy_home(home), "brain", case_id("subagent")))
      and not os.path.exists(os.path.join(agy_home(home), "brain", case_id("subagent", 2)))
      and case_id("subagent") not in listed(proj) and case_id("tools") in listed(proj), (out, said, p.stderr))
pins, p = sh(home, "pins")
check("R14e … and its pin goes with it", case_id("subagent") not in json.dumps(pins), pins)
# A conversation deleted with agy itself, in a terminal: its working copy is gone, its readable record is not —
# and its index row can be there again (seen an hour after such a delete). It is not a conversation any more.
os.remove(os.path.join(agy_home(home), "conversations", case_id("exit1") + ".db"))
turns, p = sh(home, "transcript", "--dir", proj, "--session", case_id("exit1"), "--backend", "antigravity")
turns = turns if isinstance(turns, list) else (turns or {}).get("turns", None)
check("R14g a conversation agy no longer has — its working copy gone, its record and index row still there — is not listed and not opened: "
      "it would show its history and then fail to continue",
      case_id("exit1") not in listed(proj) and turns == [] and case_id("denied") in listed(proj), (listed(proj), turns))
# …and one whose sub-agent was removed that way still deletes: the stale child is no reason to keep the parent.
kid = "cccccccc-0000-4000-8000-000000000002"
put_record(home, kid, recording("subagent", "sub", "record", home))
index_row(home, kid, "", [proj], "2026-12-07 15:05:00+00:00", parent=case_id("denied"), depth=1)
os.remove(os.path.join(agy_home(home), "conversations", kid + ".db"))
out, p = sh(home, "delete", "--dir", proj, "--session", case_id("denied"), "--backend", "antigravity", **dict(E, FAKE_AGY_KEEPS_ROW="1"))
check("R14h delete goes by the working copy, not by the index (agy's own delete was seen to leave a row behind): removed, and the stale child did not stop it",
      out == {"deleted": True, "reason": "removed"} and case_id("denied") not in listed(proj)
      and not os.path.exists(os.path.join(agy_home(home), "brain", case_id("denied"))), (out, p.stderr))
out, p = sh(home, "delete", "--dir", proj, "--session", case_id("tools"), "--backend", "antigravity",
            PERVIO_AGY_BIN=os.path.join(home, "no-such-agy"))
check("R14f with no agy on the computer nothing is deleted by hand: failed, and it says why",
      out == {"deleted": False, "reason": "failed"} and "agy" in p.stderr and case_id("tools") in listed(proj), (out, p.stderr))

# --- a computer without Antigravity, and a copy of the scripts without the module ---
bare = os.path.realpath(tempfile.mkdtemp(prefix="agy_bare_", dir="/tmp"))
rows, p = sh(bare, "list", "--dir", bare)
prj, p2 = sh(bare, "projects")
hits, p3 = sh(bare, "search", "--query", "anything")
check("R15 no Antigravity store on the computer: list, projects and search answer as before, with no rows of it",
      rows == [] and prj == [] and hits == [] and p.returncode == 0 and p2.returncode == 0 and p3.returncode == 0, (p.stderr, p2.stderr))
alone = os.path.join(bare, "bin")
os.makedirs(alone)
shutil.copy(SESSIONS, os.path.join(alone, "pervio-sessions"))
p = subprocess.run([sys.executable, os.path.join(alone, "pervio-sessions"), "list", "--dir", proj], env=dict(os.environ, HOME=home),
                   capture_output=True, text=True, timeout=60)
check("R15a a half-finished install — the session script without _pervio_agy.py beside it — still lists (no Antigravity rows), it does not die",
      p.returncode == 0 and json.loads(p.stdout or "null") == [], (p.returncode, p.stderr[-200:]))
shutil.rmtree(bare, ignore_errors=True)

# ====================================================================
print("=== the model menu ===")
def menu(**env):
    e = dict(os.environ, HOME=home, PATH="/usr/bin:/bin", PERVIO_AGY_BIN=fake, FAKE_AGY_LOG=log)
    e.update(env)
    p = subprocess.run([sys.executable, ORCH, "models"], env=e, capture_output=True, text=True, timeout=60)
    try:
        return (json.loads(p.stdout).get("chat") or {}).get("antigravity"), p
    except ValueError:
        return None, p
cache = os.path.join(home, ".pervio", "cache", "antigravity-models.json")
m, p = menu(FAKE_AGY_SIGNED_OUT="1")
check("G1 not signed in (\"Please sign in to view available models\"): the menu lists none — the phone then offers only the agent's own default — and nothing is cached",
      m == [] and not os.path.exists(cache), (m, p.stderr[-200:]))
m, p = menu()
check("G2 the menu is the account's own list, as `agy models` prints it (id, a tab, the name), in agy's order",
      m == [{"id": "gemini-4-neon-high", "note": "Gemini 4 Neon (High)"}, {"id": "gemini-4-neon-low", "note": "Gemini 4 Neon (Low)"},
            {"id": "claude-opus-5-5-high", "note": "Claude Opus 5.5 (High)"}], (m, p.stderr[-200:]))
fams = (json.loads(p.stdout).get("chat") or {}).get("antigravityFamilies")
check("G2a … and beside it the same rows as families — a model, its efforts weakest first — for the phones' two choices",
      fams == [{"key": "gemini-4-neon", "name": "Gemini 4 Neon", "first": "high",
                "efforts": [{"level": "low", "id": "gemini-4-neon-low"}, {"level": "high", "id": "gemini-4-neon-high"}]},
               {"key": "claude-opus-5-5", "name": "Claude Opus 5.5", "first": "high",
                "efforts": [{"level": "high", "id": "claude-opus-5-5-high"}]}], fams)
n = open(log).read().count("models")
m2, p = menu(FAKE_AGY_SIGNED_OUT="1")
check("G3 … and kept for a day: the next ask does not run agy again", m2 == m and open(log).read().count("models") == n
      and stat.S_IMODE(os.stat(os.path.dirname(cache)).st_mode) & 0o077 == 0, (m2, n))
os.remove(cache)
m, p = menu(PERVIO_AGY_BIN=os.path.join(home, "no-such-agy"))
check("G4 no agy on the computer: none listed — no families either — and the rest of the menu is whole", m == []
      and (json.loads(p.stdout).get("chat") or {}).get("antigravityFamilies") == []
      and "claude" in (json.loads(p.stdout).get("chat") or {}), (m, p.stderr[-200:]))

# Where a Python keeps bytecode is its own business — beside the source in a __pycache__ (most), or in a folder of
# its own (the python3 that comes with macOS, which is why a check that looked beside the scripts passed there and
# failed on Linux). So each launcher that loads _pervio_agy.py is run once with a fresh folder to keep bytecode in:
# none of the module's may be found there. The control is a module of the test's own, imported the plain way.
pyc = os.path.realpath(tempfile.mkdtemp(prefix="pervio-agy-pyc-"))
mods = os.path.realpath(tempfile.mkdtemp(prefix="pervio-agy-mod-"))
with open(os.path.join(mods, "pervio_probe_mod.py"), "w") as f:
    f.write("X = 1\n")
subprocess.run([sys.executable, "-c", "import pervio_probe_mod"], env=dict(os.environ, PYTHONPATH=mods, PYTHONPYCACHEPREFIX=pyc), timeout=60)
sh(home, "list", "--dir", proj, PYTHONPYCACHEPREFIX=pyc)
subprocess.run([sys.executable, AGS], input=recording("text", "first", "stream", home), capture_output=True, text=True, timeout=60,
               env=dict(os.environ, HOME=home, PERVIO_AGY_HOME=agy_home(home), PYTHONPYCACHEPREFIX=pyc))
menu(PYTHONPYCACHEPREFIX=pyc)
written = sorted(f for _, _, fs in os.walk(pyc) for f in fs)
check("G5 the three launchers that load _pervio_agy.py — sessions, the stream translator, the model menu — leave no bytecode of it "
      "(and this Python does write bytecode: the test's own module's is there)",
      any(f.startswith("pervio_probe_mod") for f in written) and not any(f.startswith("_pervio_agy") for f in written), written)
shutil.rmtree(pyc, ignore_errors=True)
shutil.rmtree(mods, ignore_errors=True)

shutil.rmtree(home, ignore_errors=True)
ok = all(results)
print("\n=== antigravity: %s (%d/%d) ===" % ("ALL PASS ✅" if ok else "FAILURES ❌", sum(results), len(results)))
sys.exit(0 if ok else 1)
