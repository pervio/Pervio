"""_pervio_agy — what Pervio knows about the Antigravity CLI (`agy`): the names
its tools go by, and where and how it keeps a conversation on disk. Imported by
pervio-antigravity-stream (the live channel), pervio-sessions (history, lists,
search) and _pervio_lib (the model menu), so the three say the same thing about
the same conversation. Not a launcher: it sits beside them in ~/.pervio/bin.

Everything here was read off agy 1.5.25's own files on a signed-in computer
(2026-12-07). Its store, under ~/.gemini/antigravity-cli (PERVIO_AGY_HOME
overrides, for the tests):

    conversation_summaries.db        SQLite, one row a conversation:
        conversation_id, preview (the first words asked), step_count,
        last_modified_time ("2026-12-07 14:22:58.6975+00:00"), workspace_uris
        (a JSON list of file:// folders), parent_conversation_id and
        nesting_depth (a sub-agent's conversation has both), status, killed.
        It is in WAL mode, and its -wal/-shm files are there only while an agy
        is running: opened read-only without them SQLite says "unable to open
        database file", so it is opened read-only first and, failing that, as
        an immutable file (with no agy running the file is the whole truth).
        workspace_uris is SORTED, not "cwd first", and holds every folder the
        conversation was given with --add-dir — the folders a person hands a
        conversation from the phone. Which of them the conversation was
        started in is written nowhere (the summary's own blob has the same
        list, plus a second copy of a folder that is a git root). So a
        conversation belongs to a folder that is among them and is not one
        Pervio added.
    brain/<id>/.system_generated/logs/transcript_full.jsonl
        the readable record, one JSON row a step:
        USER_INPUT       content "<USER_REQUEST>\\n…\\n</USER_REQUEST>\\n<ADDITIONAL_METADATA>…"
                         (--mode plan puts "/plan " in front of the words)
        PLANNER_RESPONSE one model request: model, thinking?, content?,
                         tool_calls? [{name, args}] — args in full (a write's
                         Content, an edit's Target and Replacement)
        GENERIC          the result of one tool call, in the order the calls
                         were made: "Created At: …\\nCompleted At: …\\n<output>";
                         status ERROR and an `error` when it failed or was refused
        ERROR_MESSAGE    `error`: what the model service said ("API error
                         (attempt 2): … No capacity available …") before a retry
        SYSTEM_MESSAGE   a notice, or a message from another conversation
                         ("[Message] … sender=<id> … content=…") — how a
                         sub-agent reports to the one that started it
        (transcript.jsonl beside it is the same rows with tool arguments
        shortened to strings.)
    brain/<id>/implementation_plan.md   the plan --mode plan writes
    conversations/<id>.db               agy's own working copy. Not read here, but
        its being there is what makes a conversation one agy HAS: `agy
        conversations list` goes by these files, `clean` removes them, and the
        index can still carry a row for one that is gone (seen: a conversation
        deleted with agy's own command was in the index again an hour later,
        its readable record never having been removed). Listed from the phone,
        such a row would open its history and then fail to continue
        ("conversation … not found") — so a row without its working copy is
        not listed.

A step's index is the same number on the live stream and in the record, so a
tool row's id — "agy-<step index of its result>" — is the same live and
reloaded, and the phone can ask for a row's detail either way.
"""
import json
import os
import re
import time

AGY_HOME = os.environ.get("PERVIO_AGY_HOME") or os.path.join(os.path.expanduser("~"), ".gemini", "antigravity-cli")
ID = re.compile(r"\A[0-9a-fA-F-]{8,64}\Z")

# Antigravity tool names → the Claude tool names the phone already renders.
# First block: seen in a real stream and record. Second: the names its init
# list and its permission rules use, kept in case a stream says them.
TOOL_NAMES = {
    "run_command": "Bash", "read_file": "Read", "write_file": "Write", "edit_file": "Edit",
    "update_steps": "TodoWrite", "search_web": "WebSearch", "invoke_subagent": "Task",

    "command": "Bash", "view_file": "Read", "write_to_file": "Write",
    "replace_file_content": "Edit", "multi_replace_file_content": "Edit", "sed_file": "Edit",
    "notebook_edit": "NotebookEdit", "grep_search": "Grep", "find_by_name": "Glob",
    "list_dir": "LS", "read_url_content": "WebFetch", "browser_subagent": "Task",
}

_PATH_KEYS = ("Path", "file_path", "path", "AbsolutePath", "TargetFile", "FilePath")
PLAN_FILE = "implementation_plan.md"
PLAN_CAP = 60000            # a plan longer than this is cut, and says so
# "Command exited with code 0.\n\nCommand output:\n…"; a command that ran long has "Duration: 1m30s\n" in front (seen)
_EXIT = re.compile(r"\A(?:Duration: [^\n]*\n)?Command exited with code (-?\d+)\.\n\n(?:Command output:\n)?", re.S)
_STAMPS = re.compile(r"\A(?:Created At: [^\n]*\n)?(?:Completed At: [^\n]*\n)?")
_SENDER = re.compile(r"\[Message\][^\n]*?sender=([0-9a-fA-F-]{8,64})[^\n]*?content=(.*?)\n?</SYSTEM_MESSAGE>", re.S)
_REQUEST = re.compile(r"\A\s*<USER_REQUEST>\n?(.*?)\n?</USER_REQUEST>\s*(?:<ADDITIONAL_METADATA>|<USER_SETTINGS_CHANGE>|\Z)", re.S)


def first(d, keys):
    for k in keys:
        v = d.get(k)
        if isinstance(v, str) and v:
            return v
    return None


def path_of(params):
    return first(params, _PATH_KEYS) if isinstance(params, dict) else None


def shown_name(raw):
    raw = str(raw or "tool")
    return TOOL_NAMES.get(raw) or (raw[:1].upper() + raw[1:])


def is_plan_path(p):
    """agy's plan artifact: <data dir>/brain/<conversation>/implementation_plan.md."""
    return isinstance(p, str) and os.path.basename(p) == PLAN_FILE and "/brain/" in p


def read_plan(path):
    try:
        with open(path, "r", encoding="utf-8", errors="replace") as f:
            text = f.read(PLAN_CAP + 1)
    except OSError:
        return ""
    return text if len(text) <= PLAN_CAP else text[:PLAN_CAP] + "\n\n… (the plan is longer; the rest is in %s)" % path


def tool_input(raw, shown, params):
    """The fields the phone's tool rows read (file_path, command, todos…), under
    whichever name the agent used; everything else as it came."""
    if not isinstance(params, dict):
        return {} if params is None else {"input": params}
    inp = dict(params)
    if shown in ("Read", "Write", "Edit", "NotebookEdit"):
        p = path_of(params)
        if p:
            inp["file_path"] = p
        if shown == "Write":
            c = params.get("Content") if isinstance(params.get("Content"), str) else params.get("content")
            if isinstance(c, str):
                inp["content"] = c
        if shown == "Edit":
            old = params.get("Target") if isinstance(params.get("Target"), str) else params.get("old_string")
            new = params.get("Replacement") if isinstance(params.get("Replacement"), str) else params.get("new_string")
            if isinstance(old, str):
                inp["old_string"] = old
            if isinstance(new, str):
                inp["new_string"] = new
    elif shown == "Bash":
        c = first(params, ("CommandLine", "command", "Command"))
        if c is not None:
            inp["command"] = c
    elif shown in ("Grep", "Glob"):
        q = first(params, ("Query", "Pattern", "pattern", "query"))
        if q is not None:
            inp["pattern"] = q
    elif shown in ("WebFetch", "WebSearch"):
        u = first(params, ("Url", "url"))
        q = first(params, ("query", "Query"))
        if u is not None:
            inp["url"] = u
        if q is not None:
            inp["query"] = q
    elif shown == "TodoWrite":
        steps = params.get("steps")
        if isinstance(steps, str):                  # the short record keeps it as a JSON string
            try:
                steps = json.loads(steps)
            except ValueError:
                steps = None
        if isinstance(steps, list):
            words = {"done": "completed", "in_progress": "in_progress", "pending": "pending"}
            inp = {"todos": [{"content": str(s.get("title") or ""), "activeForm": str(s.get("title") or ""),
                              "status": words.get(s.get("status"), "pending")}
                             for s in steps if isinstance(s, dict)]}
    elif shown == "Task":
        inp = {"description": str(params.get("Role") or params.get("role") or "Sub-agent")[:300],
               "prompt": str(params.get("Prompt") or params.get("initial_prompt") or ""),
               "subagent_type": str(params.get("TypeName") or params.get("type_name") or "")}
    return inp


def clean_output(raw, out):
    """(text, failed) of a tool's output. A command's is unwrapped from agy's
    frame — "Command exited with code N.\\n\\nCommand output:\\n…" — and a
    non-zero code is a failure, as it is in Claude's Bash."""
    if out is None:
        return "", False
    if not isinstance(out, str):
        return json.dumps(out, ensure_ascii=False)[:4000], False
    if raw in ("run_command", "command"):
        m = _EXIT.match(out)
        if m:
            code = int(m.group(1))
            body = out[m.end():].replace("\r\n", "\n")
            if body.strip() == "No output from the command.":
                body = ""
            if code != 0:
                body = (body.rstrip("\n") + "\n" if body.strip() else "") + "Exit code %d" % code
            return body, code != 0
        return out.replace("\r\n", "\n"), False
    return out, False


# ---------- the record on disk ----------
def transcript_file(cid):
    if not isinstance(cid, str) or not ID.match(cid):
        return None
    fp = os.path.join(AGY_HOME, "brain", cid, ".system_generated", "logs", "transcript_full.jsonl")
    return fp if os.path.isfile(fp) else None


def transcript_rows(cid):
    """The rows of a conversation's record, [] when there is none."""
    fp = transcript_file(cid)
    rows = []
    if not fp:
        return rows
    try:
        with open(fp, "r", encoding="utf-8", errors="replace") as f:
            for line in f:
                try:
                    o = json.loads(line)
                except ValueError:
                    continue
                if isinstance(o, dict):
                    rows.append(o)
    except OSError:
        pass
    return rows


def row_at(cid, idx, tries=4):
    """The record's row for one step. The row is written about when the stream
    says the step, so a miss is asked again for a moment (0.6 s at most)."""
    for i in range(tries):
        for o in reversed(transcript_rows(cid)):
            if o.get("step_index") == idx:
                return o
        if i + 1 < tries:
            time.sleep(0.2)
    return None


def message_from(row):
    """(sender id, text) of a SYSTEM_MESSAGE row one conversation sent another
    — how a sub-agent reports — or (None, None)."""
    m = _SENDER.search((row or {}).get("content") or "")
    return (m.group(1), m.group(2).strip()) if m else (None, None)


def last_words(cid):
    """What a conversation said last: its last model row's text."""
    for o in reversed(transcript_rows(cid)):
        if o.get("type") == "PLANNER_RESPONSE" and isinstance(o.get("content"), str) and o["content"].strip():
            return o["content"].strip()
    return ""


def user_text(content):
    """The person's words out of a USER_INPUT row: agy wraps them in
    <USER_REQUEST>…</USER_REQUEST>, follows them with its own metadata, and in
    plan mode writes "/plan " in front."""
    if not isinstance(content, str):
        return ""
    m = _REQUEST.match(content)
    text = m.group(1) if m else content
    if not m and "</USER_REQUEST>" in content:
        text = content.split("</USER_REQUEST>")[0].replace("<USER_REQUEST>", "", 1)
    text = text.strip()
    if text.startswith("/plan "):
        text = text[6:].lstrip()
    return text


def result_text(row):
    """A GENERIC row's output without agy's two time stamps."""
    c = (row or {}).get("content")
    return _STAMPS.sub("", c, count=1) if isinstance(c, str) else ""


def messages(cid):
    """The record as Claude-shaped messages, in order: ("user", text) and
    ("assistant", [content blocks]) — text, thinking and tool_use blocks whose
    ids are the ones the live stream gave ("agy-<step index of the result>").
    A write of the plan file is the plan (ExitPlanMode), as it is live. What a
    refused step said is kept as a text block: the turn ended there, and
    without it a reloaded conversation shows tool rows and no reason."""
    rows = transcript_rows(cid)
    out = []
    n = len(rows)
    for i, o in enumerate(rows):
        kind = o.get("type")
        if kind == "USER_INPUT":
            text = user_text(o.get("content"))
            if text:
                out.append(("user", text))
            continue
        if kind != "PLANNER_RESPONSE":
            continue
        blocks = []
        if isinstance(o.get("thinking"), str) and o["thinking"].strip():
            blocks.append({"type": "thinking", "thinking": o["thinking"].strip()})
        if isinstance(o.get("content"), str) and o["content"].strip():
            blocks.append({"type": "text", "text": o["content"].strip()})
        calls = [c for c in (o.get("tool_calls") or []) if isinstance(c, dict)]
        # the results of this row's calls: the rows that follow it, one a call, in order
        results, j = [], i + 1
        while j < n and len(results) < len(calls):
            t = rows[j].get("type")
            if t in ("PLANNER_RESPONSE", "USER_INPUT"):
                break
            if t not in ("ERROR_MESSAGE", "SYSTEM_MESSAGE"):
                results.append(rows[j])
            j += 1
        refused = ""
        for k, c in enumerate(calls):
            raw = c.get("name") or "tool"
            args = c.get("args") if isinstance(c.get("args"), dict) else {}
            res = results[k] if k < len(results) else None
            step = res.get("step_index") if isinstance(res, dict) else None
            call_id = "agy-%s" % step if step is not None else "agy-%s-%d" % (o.get("step_index"), k)
            shown = shown_name(raw)
            if shown in ("Write", "Edit") and is_plan_path(path_of(args)) and not (res or {}).get("error"):
                plan = args.get("Content") if (shown == "Write" and isinstance(args.get("Content"), str)) else read_plan(path_of(args))
                if plan:
                    blocks.append({"type": "tool_use", "id": call_id, "name": "ExitPlanMode", "input": {"plan": plan}})
                    continue
            blocks.append({"type": "tool_use", "id": call_id, "name": shown, "input": tool_input(raw, shown, args)})
            err = (res or {}).get("error")
            if isinstance(err, str) and "denied permission" in err:
                refused = err.strip().split("\n")[0].split(": user denied permission")[0].rstrip(":")
        if refused:
            blocks.append({"type": "text", "text": "(Antigravity stopped here: it needed an approval it had nobody to "
                           "ask for — %s.)" % refused[:400]})
        if blocks:
            out.append(("assistant", blocks))
    return out


def tool_call(cid, tool_id):
    """The Claude-shaped tool_use block with this id, or None."""
    for role, blocks in messages(cid):
        if role != "assistant":
            continue
        for b in blocks:
            if b.get("type") == "tool_use" and b.get("id") == tool_id:
                return b
    return None


# ---------- the index ----------
def _uri_path(u):
    from urllib.parse import urlparse, unquote
    if not isinstance(u, str):
        return ""
    if u.startswith("file://"):
        return unquote(urlparse(u).path)
    return u if u.startswith("/") else ""


def _stamp(s):
    """Seconds since 1970 of "2026-12-07 14:22:58.6975+00:00", 0 when it is not one."""
    from datetime import datetime, timezone
    m = re.match(r"\A(\d{4})-(\d\d)-(\d\d)[ T](\d\d):(\d\d):(\d\d)(?:\.\d+)?\s*(Z|[+-]\d\d:?\d\d)?", s or "")
    if not m:
        return 0
    y, mo, d, h, mi, sec = (int(x) for x in m.groups()[:6])
    off = m.group(7) or "Z"
    secs = 0
    if off != "Z":
        sign = -1 if off[0] == "-" else 1
        digits = off[1:].replace(":", "")
        secs = sign * (int(digits[:2]) * 3600 + int(digits[2:4]) * 60)
    try:
        return int(datetime(y, mo, d, h, mi, sec, tzinfo=timezone.utc).timestamp()) - secs
    except ValueError:
        return 0


def working_copy(cid):
    return os.path.join(AGY_HOME, "conversations", cid + ".db")


def summaries():
    """Every conversation agy has — indexed, and with its working copy on disk:
    [{id, preview, modified, dirs, parent, depth, steps}] — [] when there is no
    store, or it cannot be read."""
    import sqlite3
    db = os.path.join(AGY_HOME, "conversation_summaries.db")
    if not os.path.isfile(db):
        return []
    rows = None
    for how in ("mode=ro", "immutable=1"):
        try:
            c = sqlite3.connect("file:%s?%s" % (db.replace("?", "%3f").replace("#", "%23"), how), uri=True, timeout=2)
            try:
                rows = c.execute("select conversation_id, preview, last_modified_time, workspace_uris, "
                                 "parent_conversation_id, nesting_depth, step_count from conversation_summaries").fetchall()
            finally:
                c.close()
            break
        except sqlite3.Error:
            rows = None
    out = []
    for r in rows or []:
        cid = r[0]
        if not isinstance(cid, str) or not ID.match(cid) or not os.path.isfile(working_copy(cid)):
            continue
        try:
            uris = json.loads(r[3]) if r[3] else []
        except ValueError:
            uris = []
        dirs = [p for p in (_uri_path(u) for u in uris if isinstance(u, str)) if p]
        fp = transcript_file(cid)
        modified = _stamp(r[2] if isinstance(r[2], str) else "")
        if not modified and fp:
            modified = int(os.path.getmtime(fp))
        out.append({"id": cid, "preview": (r[1] or "") if isinstance(r[1], str) else "", "modified": modified,
                    "dirs": dirs, "parent": r[4] or "", "depth": int(r[5] or 0), "steps": int(r[6] or 0)})
    return out


def first_user_text(cid):
    """The first words asked, read without loading the whole record."""
    fp = transcript_file(cid)
    if not fp:
        return ""
    try:
        with open(fp, "r", encoding="utf-8", errors="replace") as f:
            for line in f:
                if '"USER_INPUT"' not in line:
                    continue
                try:
                    o = json.loads(line)
                except ValueError:
                    continue
                if isinstance(o, dict) and o.get("type") == "USER_INPUT":
                    text = user_text(o.get("content"))
                    if text:
                        return text
    except OSError:
        pass
    return ""


def delete(cid):
    """Take one conversation out of agy's store with agy's own command
    (`agy conversations clean --yes <id>`), and the conversations of the
    sub-agents it started after it. Seen on agy 1.5.25: the command removes the
    working copy (conversations/<id>.db), the index row and the presence lock,
    leaves the readable record (brain/<id>), exits 0 whether or not it found
    the id — and given several ids of which ONE is unknown, removes none
    ("Error: conversation … not found"). So each id is its own command, what is
    believed is the working copy being gone, and the record is removed here.
    (ok, words)."""
    import shutil
    import subprocess
    if not isinstance(cid, str) or not ID.match(cid):
        return False, "bad conversation id"
    agy = find_cli()
    if not agy:
        return False, "antigravity cli (agy) not found"
    children = [r["id"] for r in summaries() if r["parent"] == cid]

    def clean(one):
        try:
            p = subprocess.run([agy, "conversations", "clean", "--yes", one], capture_output=True, text=True,
                               timeout=30, stdin=subprocess.DEVNULL)
        except (OSError, subprocess.SubprocessError) as e:
            return str(e)
        return (p.stderr or p.stdout or "").strip()[-300:]

    words = clean(cid)
    if os.path.isfile(working_copy(cid)):
        return False, words
    gone = [cid]
    for child in children:              # best effort: the conversation asked about is gone either way
        clean(child)
        if not os.path.isfile(working_copy(child)):
            gone.append(child)
    for one in gone:
        brain = os.path.join(AGY_HOME, "brain", one)
        if os.path.isdir(brain) and not os.path.islink(brain):
            shutil.rmtree(brain, ignore_errors=True)
    return True, ""


# ---------- the program ----------
def find_cli():
    import shutil
    forced = os.environ.get("PERVIO_AGY_BIN")
    if forced:
        return forced if os.access(forced, os.X_OK) else ""
    p = shutil.which("agy")
    if p:
        return p
    for d in (os.path.expanduser("~/.local/bin"), "/opt/homebrew/bin", "/usr/local/bin"):
        c = os.path.join(d, "agy")
        if os.access(c, os.X_OK):
            return c
    return ""


LEVELS = ("low", "medium", "high", "xhigh", "max")      # agy's own --effort values, weakest first
_LEVEL_LABEL = re.compile(r"\A(.*\S)\s*\((low|medium|high|xhigh|max)\)\Z", re.I)


def families(rows):
    """agy lists a model once for each effort it can run at — "gemini-4-neon-high",
    "Gemini 4 Neon (High)" — and the phones show that as two choices, the model
    and its effort, as they show the other engines'. [{key, name, first,
    efforts: [{level, id}]}] in agy's order, a family's efforts weakest first,
    `first` the effort of the row agy lists first for it.

    A row is put in a family only when BOTH its parts say so: the label ends in
    "(<an effort>)" and the id ends in "-<that effort>". The family is then the
    id without that ending, named by the label without the brackets. Any other
    row — "Orchestrator (Neon)", an id that does not end in its label's effort,
    a second row for an effort its family has already — stays a row of its own:
    {key: its id, name: its label, efforts: []}, shown as agy shows it. Nothing
    is guessed, and a model is always asked for by an id agy itself printed."""
    order, fam = [], {}
    ids = {r.get("id") for r in rows if isinstance(r, dict)}
    for r in rows:
        if not isinstance(r, dict) or not isinstance(r.get("id"), str) or not r["id"]:
            continue
        mid, label = r["id"], r.get("note") if isinstance(r.get("note"), str) else ""
        m = _LEVEL_LABEL.match(label)
        level = m.group(2).lower() if m else ""
        base = mid[:-len(level) - 1] if level and mid.lower().endswith("-" + level) else ""
        f = fam.get(base) if base else None
        if (not base or base in ids or (f is not None and (f["name"] != m.group(1) or any(e["level"] == level for e in f["efforts"])))):
            order.append({"key": mid, "name": label or mid, "first": "", "efforts": []})
            continue
        if f is None:
            f = fam[base] = {"key": base, "name": m.group(1), "first": level, "efforts": []}
            order.append(f)
        f["efforts"].append({"level": level, "id": mid})
    for f in order:
        f["efforts"].sort(key=lambda e: LEVELS.index(e["level"]))
    return order


def models(max_age=86400):
    """[{id, note}] from `agy models` — "<id>\\t<label>" lines after a
    "Fetching available models..." line (seen: 20 of them, each family in
    several efforts, the effort part of the id) — cached for a day in
    ~/.pervio/cache/antigravity-models.json. [] when there is no agy, no
    sign-in ("Please sign in to view available models"), or no answer in time:
    the phone then offers only "the agent's own default", which is honest."""
    import subprocess
    cache = os.path.join(os.path.expanduser("~"), ".pervio", "cache", "antigravity-models.json")
    try:
        if time.time() - os.path.getmtime(cache) < max_age:
            with open(cache, "r", encoding="utf-8") as f:
                data = json.load(f)
            if isinstance(data, list) and data:
                return data
    except (OSError, ValueError):
        pass
    agy = find_cli()
    if not agy:
        return []
    try:
        p = subprocess.run([agy, "models"], capture_output=True, text=True, timeout=12, stdin=subprocess.DEVNULL)
    except (OSError, subprocess.SubprocessError):
        return []
    out = []
    for line in p.stdout.splitlines():
        m = re.match(r"\A\s*([A-Za-z0-9][\w.\-]*)\t+\s*(.+?)\s*\Z", line)
        if m:
            out.append({"id": m.group(1), "note": m.group(2)})
    if out:
        try:
            os.makedirs(os.path.dirname(cache), mode=0o700, exist_ok=True)
            tmp = cache + ".tmp.%d" % os.getpid()
            with open(tmp, "w", encoding="utf-8") as f:
                json.dump(out, f)
            os.replace(tmp, cache)
        except OSError:
            pass
    return out
