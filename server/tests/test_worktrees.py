#!/usr/bin/env python3
"""Regression tests for how the scripts add and remove git worktrees: the
repository's turn (_pervio_lib.WorktreeTurn), the add that can be tried again
(_pervio_lib.worktree_add), and their callers — run_child, which every fan-out
child and every pervio-dispatch child goes through, and pervio-orchestrate's
step and integration worktrees. Hermetic: scratch repositories under /tmp, an
isolated $HOME, the committed shim `claude` — zero model calls.

Why (2026-11-30). test_fanout.py failed about one run in five with one child
reported `start_failed`. What git said, caught from a throwaway copy of the
scripts that wrote it down:

    first : fatal: failed to read .git/worktrees/wt/commondir: Undefined error: 0
    second: fatal: a branch named 'pervio/wf-…/dispatch/fanout/work/0' already exists

Several `git worktree add` at once: one of them listed the repository's
worktrees while another's was half written, and died — after it had made its
branch. The retry asked for that branch with -b again and was refused. W1
replays exactly that; W2 shows the same retry never worked for the case it was
written for either (a registration left by a crash)."""
import base64
import importlib.machinery
import importlib.util
import json
import os
import re
import shutil
import signal
import subprocess
import sys
import tempfile
import threading
import time
os.environ.setdefault("PERVIO_RUN_IDLE_GRACE", "1.5")   # a living run ends a beat after its reply here, not 180 s

HERE = os.path.dirname(os.path.realpath(__file__))
BIN = os.path.realpath(os.path.join(HERE, "..", "bin"))
ORCH = os.path.join(BIN, "pervio-orchestrate")
SHIM = os.path.join(HERE, "shim")

_l = importlib.machinery.SourceFileLoader("plib_wt", os.path.join(BIN, "_pervio_lib.py"))
plib = importlib.util.module_from_spec(importlib.util.spec_from_loader("plib_wt", _l))
_l.exec_module(plib)
REAL_GIT = plib.git

results = []


def check(name, cond, detail=""):
    results.append(bool(cond))
    print(("PASS " if cond else "FAIL ") + name + (("  [" + str(detail)[:300] + "]") if (detail and not cond) else ""))


def g(cwd, *a):
    p = subprocess.run(["git", "-C", cwd] + list(a), capture_output=True, text=True)
    return p.returncode, p.stdout.strip(), p.stderr.strip()


root = tempfile.mkdtemp(prefix="wtt_", dir="/tmp")


def mkrepo():
    """A repository with two commits: `old` (the first) and HEAD."""
    d = tempfile.mkdtemp(prefix="repo_", dir=root)
    for a in (["init", "-q", "-b", "main"], ["config", "user.email", "t@t"], ["config", "user.name", "t"]):
        subprocess.run(["git", "-C", d] + a, capture_output=True)
    for n in ("one", "two"):
        open(os.path.join(d, "base.txt"), "a").write(n + "\n")
        subprocess.run(["git", "-C", d, "add", "-A"], capture_output=True)
        subprocess.run(["git", "-C", d, "commit", "-qm", n], capture_output=True)
    return d, g(d, "rev-parse", "HEAD")[1], g(d, "rev-parse", "HEAD~1")[1]


def spot():
    """A path for a worktree, as run_child lays one out: <child dir>/wt."""
    return os.path.join(tempfile.mkdtemp(prefix="child_", dir=root), "wt")


def listed(repo):
    return [l.split()[0] for l in g(repo, "worktree", "list")[1].splitlines()]


def counting(run=None):
    """The caller's git, with every `worktree add` it is asked for written down."""
    adds = []

    def run_git(cwd, *args):
        if args[:2] == ("worktree", "add"):
            adds.append(list(args))
        return (run or REAL_GIT)(cwd, *args)
    return run_git, adds


COMMONDIR = ("Preparing worktree (new branch 'x')\n"
             "fatal: failed to read .git/worktrees/wt1/commondir: Undefined error: 0")


def dying_first(words=COMMONDIR):
    """A git whose FIRST `worktree add` dies the way git did: with -b, after it
    has made the branch. Everything else is the real git."""
    seen = []

    def run_git(cwd, *args):
        if args[:2] == ("worktree", "add"):
            seen.append(list(args))
            if len(seen) == 1:
                if "-b" in args:
                    REAL_GIT(cwd, "branch", args[args.index("-b") + 1], args[-1])
                return 128, "", words
        return REAL_GIT(cwd, *args)
    return run_git, seen


# ---------------- W1: the failure that was measured, replayed ----------------
print("=== W1 a first try that dies after making its branch is followed by one that works ===")
repo, head, old = mkrepo()
wt = spot()
run_git, adds = dying_first()
rc, e = plib.worktree_add(run_git, repo, wt, head, "pervio/wf-x/dispatch/fanout/work/0")
check("W1 the worktree is there", rc == 0 and e == "" and os.path.isfile(os.path.join(wt, "base.txt")), (rc, e))
check("W1 on the branch it was asked for, at the commit it was asked for",
      g(wt, "rev-parse", "--abbrev-ref", "HEAD")[1] == "pervio/wf-x/dispatch/fanout/work/0" and g(wt, "rev-parse", "HEAD")[1] == head)
check("W1 the second try took the branch the first had left, and did not ask for it with -b again",
      len(adds) == 2 and adds[1] == ["worktree", "add", wt, "pervio/wf-x/dispatch/fanout/work/0"], adds)

# ---------------- W2: a registration left by a crash, real git throughout ----------------
print("=== W2 a registration left by a crash: prune, then a try that works ===")
repo, head, old = mkrepo()
wt = spot()
g(repo, "worktree", "add", wt, "-b", "before-the-crash", head)
shutil.rmtree(wt)                                   # the crash took the folder; git still has it registered
run_git, adds = counting()
rc, e = plib.worktree_add(run_git, repo, wt, head, "after-the-crash")
check("W2 git itself refuses the first try, and has made the branch by then",
      len(adds) >= 2 and adds[0][3:5] == ["-b", "after-the-crash"], adds)
check("W2 the worktree is there on the new branch", rc == 0 and g(wt, "rev-parse", "--abbrev-ref", "HEAD")[1] == "after-the-crash", (rc, e))
check("W2 the stale registration is gone and the new one is the only other", sorted(os.path.realpath(p) for p in listed(repo)) == sorted([os.path.realpath(repo), os.path.realpath(wt)]), listed(repo))

# ---------------- W3: a branch that is someone's work is not taken ----------------
print("=== W3 a branch of that name somewhere else stays a failure ===")
repo, head, old = mkrepo()
wt = spot()
g(repo, "branch", "taken", old)
run_git, adds = counting()
rc, e = plib.worktree_add(run_git, repo, wt, head, "taken")
check("W3 refused, in git's own words", rc != 0 and "a branch named 'taken' already exists" in e, (rc, e))
check("W3 the branch is where it was, and no worktree was made",
      g(repo, "rev-parse", "taken")[1] == old and not os.path.exists(wt) and len(listed(repo)) == 1, listed(repo))
check("W3 three tries, every one with -b — never the branch as it stands", len(adds) == 3 and all("-b" in a for a in adds), adds)

# ---------------- W4: the same name at the same commit is the same branch ----------------
print("=== W4 a branch of that name already at the commit asked for is taken ===")
repo, head, old = mkrepo()
wt = spot()
g(repo, "branch", "same", head)
rc, e = plib.worktree_add(REAL_GIT, repo, wt, head, "same")
check("W4 the worktree is there on it", rc == 0 and g(wt, "rev-parse", "--abbrev-ref", "HEAD")[1] == "same" and g(wt, "rev-parse", "HEAD")[1] == head, (rc, e))
wt2 = spot()
rc, e = plib.worktree_add(REAL_GIT, repo, wt2, head, "same")
check("W4 but not twice: a branch checked out in one worktree is not given to another", rc != 0 and not os.path.exists(wt2), (rc, e))

# ---------------- W5: no branch — detached ----------------
print("=== W5 without a branch the worktree is detached, and a failed first try is simply tried again ===")
repo, head, old = mkrepo()
wt = spot()
rc, e = plib.worktree_add(REAL_GIT, repo, wt, old)
check("W5 detached at the commit asked for", rc == 0 and g(wt, "symbolic-ref", "-q", "HEAD")[0] != 0 and g(wt, "rev-parse", "HEAD")[1] == old, (rc, e))
wt = spot()
run_git, adds = dying_first()
rc, e = plib.worktree_add(run_git, repo, wt, head)
check("W5 a first try that died: the same command again, and it is there",
      rc == 0 and len(adds) == 2 and adds[0] == adds[1] == ["worktree", "add", "--detach", wt, head], (rc, e, adds))

# ---------------- W6: what is said when every try fails ----------------
print("=== W6 a failure says what the last try said, and what the first did when that differs ===")
repo, head, old = mkrepo()
wt = spot()
g(repo, "branch", "elsewhere", old)


def first_differs(cwd, *args, _n=[0]):
    if args[:2] == ("worktree", "add"):
        _n[0] += 1
        if _n[0] == 1:
            return 128, "", "Preparing worktree (new branch 'elsewhere')\nfatal: the first reason"
    return REAL_GIT(cwd, *args)


rc, e = plib.worktree_add(first_differs, repo, wt, head, "elsewhere")
check("W6 both are in the words", rc != 0 and "already exists" in e and e.endswith("(first try: fatal: the first reason)"), e)
rc, e = plib.worktree_add(REAL_GIT, repo, wt, head, "elsewhere")
check("W6 said once when every try said the same", rc != 0 and "first try" not in e and "already exists" in e, e)
rc, e = plib.worktree_add(REAL_GIT, repo, spot(), "0000000000000000000000000000000000000000", "nowhere")
check("W6 a commit that does not exist fails as itself", rc != 0 and e and "already exists" not in e.split("(first try")[0], e)

# ---------------- W7: one thread at a time ----------------
print("=== W7 the turn: one thread of a process at a time ===")
repo, head, old = mkrepo()
spans = []


def hold(_):
    with plib.WorktreeTurn(REAL_GIT, repo) as turn:
        a = time.time()
        time.sleep(0.04)
        spans.append((a, time.time(), turn.held))


ts = [threading.Thread(target=hold, args=(i,)) for i in range(6)]
[t.start() for t in ts]
[t.join() for t in ts]
spans.sort()
check("W7 all six had the turn", len(spans) == 6 and all(s[2] for s in spans), spans)
check("W7 and no two at once", all(spans[i + 1][0] >= spans[i][1] for i in range(5)),
      [round(spans[i + 1][0] - spans[i][1], 4) for i in range(5)])
check("W7 the lock is a file in the repository's own git directory", os.path.isfile(os.path.join(repo, ".git", "pervio-worktrees"))
      and g(repo, "status", "--porcelain")[1] == "")

# ---------------- W8: one process at a time ----------------
print("=== W8 the turn: one process at a time ===")
log = os.path.join(root, "turns.log")
HOLDER = ("import sys, time; sys.path.insert(0, %r); import _pervio_lib as L\n"
          "with L.WorktreeTurn(L.git, sys.argv[1], wait=float(sys.argv[3])) as t:\n"
          "    a = time.time(); print('held' if t.held else 'not held', flush=True); time.sleep(float(sys.argv[2])); b = time.time()\n"
          "    open(sys.argv[4], 'a').write('%%f %%f %%d\\n' %% (a, b, t.held))\n") % BIN
ps = [subprocess.Popen([sys.executable, "-c", HOLDER, repo, "0.15", "30", log], stdout=subprocess.PIPE, text=True) for _ in range(4)]
[p.wait() for p in ps]
[p.stdout.close() for p in ps]
rows = sorted(tuple(float(x) for x in l.split()) for l in open(log))
check("W8 all four had the turn", len(rows) == 4 and all(r[2] == 1 for r in rows), rows)
check("W8 and no two at once", all(rows[i + 1][0] >= rows[i][1] for i in range(3)), [round(rows[i + 1][0] - rows[i][1], 4) for i in range(3)])

# ---------------- W9: nobody waits for ever ----------------
print("=== W9 the wait for the turn ends: at its limit, and when the holder dies ===")
p = subprocess.Popen([sys.executable, "-c", HOLDER, repo, "60", "30", log], stdout=subprocess.PIPE, text=True)
said = p.stdout.readline().strip()
t0 = time.time()
with plib.WorktreeTurn(REAL_GIT, repo, wait=0.3) as turn:
    waited, held = time.time() - t0, turn.held
check("W9 another process holds it", said == "held", said)
check("W9 after the limit the work goes ahead without the turn", held is False and 0.25 <= waited < 15.0, (held, waited))   # the holder sleeps 60 s: a wait with no end would be that long
wt = spot()
old_wait = plib.WT_TURN_WAIT
plib.WT_TURN_WAIT = 0.3
rc, e = plib.worktree_add(REAL_GIT, repo, wt, head, "without-the-turn")
plib.WT_TURN_WAIT = old_wait
check("W9 and a worktree is still added then", rc == 0 and os.path.isdir(wt), (rc, e))
os.kill(p.pid, signal.SIGKILL)
p.wait()
p.stdout.close()
t0 = time.time()
with plib.WorktreeTurn(REAL_GIT, repo, wait=5) as turn:
    waited, held = time.time() - t0, turn.held
check("W9 a holder that died has let go", held is True and waited < 4.0, (held, waited))

# ---------------- W10: no lock to be had ----------------
print("=== W10 where the lock cannot be had, everything works as it did ===")
repo, head, old = mkrepo()


def no_common_dir(cwd, *args):
    if args[:2] == ("rev-parse", "--git-common-dir"):
        return 128, "", "fatal: not this time"
    return REAL_GIT(cwd, *args)


with plib.WorktreeTurn(no_common_dir, repo) as turn:
    check("W10 no turn, and no waiting for one", turn.held is False and turn.f is None)
wt = spot()
rc, e = plib.worktree_add(no_common_dir, repo, wt, head, "unlocked")
check("W10 the worktree is added all the same", rc == 0 and os.path.isdir(wt) and not os.path.exists(os.path.join(repo, ".git", "pervio-worktrees")), (rc, e))

# A filesystem that cannot lock is not "someone else has the turn": it is not waited for.
import errno                                                          # noqa: E402
real_flock = plib.fcntl.flock


def no_flock(f, how):
    raise OSError(errno.ENOTSUP, "Operation not supported")


plib.fcntl.flock = no_flock
try:
    t0 = time.time()
    with plib.WorktreeTurn(REAL_GIT, repo, wait=30) as turn:
        waited, held = time.time() - t0, turn.held
    wt = spot()
    rc, e = plib.worktree_add(REAL_GIT, repo, wt, head, "no-flock")
finally:
    plib.fcntl.flock = real_flock
check("W10 a filesystem without locks: no turn, and none of the wait", held is False and waited < 10.0, (held, waited))
check("W10 and the worktree is added all the same", rc == 0 and os.path.isdir(wt), (rc, e))

# ---------------- W11: run_child adds and removes in the turn ----------------
print("=== W11 run_child: its add and its remove are both made in the turn ===")
repo, head, old = mkrepo()
FAKE = os.path.join(root, "fake-chat")
with open(FAKE, "w") as f:
    f.write("#!/usr/bin/env python3\n"
            "import json, os, sys\n"
            "d = sys.argv[sys.argv.index('--dir') + 1]\n"
            "open(os.path.join(d, 'written-by-the-child.txt'), 'w').write('x')\n"
            "print(json.dumps({'type': 'result', 'result': 'ran in ' + os.path.basename(os.path.dirname(d)) + ' ' + str(os.path.isfile(os.path.join(d, 'base.txt'))), 'total_cost_usd': 0.1}))\n")
os.chmod(FAKE, 0o755)
in_turn = []


def probing(cwd, *args):
    """The real git; before an add or a remove, is the repository's turn taken?"""
    if args[:2] in (("worktree", "add"), ("worktree", "remove"), ("worktree", "prune")):
        import fcntl
        with open(os.path.join(repo, ".git", "pervio-worktrees"), "a") as probe:
            try:
                fcntl.flock(probe, fcntl.LOCK_EX | fcntl.LOCK_NB)
                fcntl.flock(probe, fcntl.LOCK_UN)
                in_turn.append((args[1], False))
            except OSError:
                in_turn.append((args[1], True))
    return REAL_GIT(cwd, *args)


plib.git = probing
try:
    cdir = tempfile.mkdtemp(prefix="rc_", dir=root)
    ok_, text_, cost_, err_ = plib.run_child(base64.b64encode(b"do it").decode(), "claude", "acceptEdits", repo, cdir, "pervio/wf-t/dispatch/s/1", 0, 60, FAKE)
    check("W11 the child ran in a worktree of the repository", ok_ and text_ == "ran in " + os.path.basename(cdir) + " True", (ok_, text_, err_))
    check("W11 the add and the remove each found the turn taken", in_turn == [("add", True), ("remove", True)], in_turn)
    check("W11 the worktree is gone afterwards, what the child wrote with it, and the repository untouched",
          not os.path.exists(os.path.join(cdir, "wt")) and len(listed(repo)) == 1 and g(repo, "status", "--porcelain")[1] == "")
    # A start that cannot be made says why.
    g(repo, "branch", "pervio/wf-t/dispatch/s/2", old)
    try:
        plib.run_child(base64.b64encode(b"do it").decode(), "claude", "acceptEdits", repo, tempfile.mkdtemp(prefix="rc_", dir=root), "pervio/wf-t/dispatch/s/2", 0, 60, FAKE)
        check("W11 a branch that is someone's stops the child", False, "run_child returned")
    except plib.DispatchError as de:
        check("W11 a branch that is someone's stops the child: start_failed, with git's words",
              de.code == "start_failed" and de.detail.startswith("worktree: ") and "already exists" in de.detail, (de.code, de.detail))
    # worktree_add's own tries — the first, the prune after it, the next — are all made in the turn.
    del in_turn[:]
    wt = spot()
    g(repo, "worktree", "add", wt, "-b", "left-registered", head)
    shutil.rmtree(wt)
    rc, e = plib.worktree_add(probing, repo, wt, head, "after-it")
    check("W11 worktree_add: the try that failed, the prune and the try that worked each found the turn taken",
          rc == 0 and in_turn == [("add", True), ("prune", True), ("add", True)], (rc, e, in_turn))
finally:
    plib.git = REAL_GIT

# ---------------- W12: every place the scripts change worktrees ----------------
print("=== W12 no script adds, removes or prunes a worktree outside the turn ===")


def unguarded(path):
    """Lines that name `git worktree add|remove|prune` with no WorktreeTurn `with` above them at a smaller indent."""
    lines = open(path, encoding="utf-8").read().split("\n")
    out = []
    for i, line in enumerate(lines):
        m = re.search(r'"worktree", "(add|remove|prune)"', line)
        if not m or line.lstrip().startswith("#"):
            continue
        indent = len(line) - len(line.lstrip())
        j, guarded = i - 1, False
        while j >= 0:
            up = lines[j]
            if up.strip():
                ind = len(up) - len(up.lstrip())
                if ind < indent:
                    if up.lstrip().startswith("with ") and "WorktreeTurn(" in up:
                        guarded = True
                        break
                    if up.lstrip().startswith("def "):
                        # worktree_add builds its commands above its `with` and runs them inside it (W11 probes that).
                        guarded = up.lstrip().startswith("def worktree_add(")
                        break
                    indent = ind
            j -= 1
        if not guarded:
            out.append("%s:%d %s" % (os.path.basename(path), i + 1, line.strip()[:70]))
    return out


found = {os.path.basename(p): len(re.findall(r'"worktree", "(?:add|remove|prune)"', open(p, encoding="utf-8").read())) for p in (os.path.join(BIN, "_pervio_lib.py"), ORCH)}
check("W12 the places are where this test expects them", found == {"_pervio_lib.py": 5, "pervio-orchestrate": 4}, found)
check("W12 the library: every one is in a turn", unguarded(os.path.join(BIN, "_pervio_lib.py")) == [], unguarded(os.path.join(BIN, "_pervio_lib.py")))
check("W12 the orchestrator: every one is in a turn", unguarded(ORCH) == [], unguarded(ORCH))
others = [n for n in sorted(os.listdir(BIN)) if n not in ("_pervio_lib.py", "pervio-orchestrate") and os.path.isfile(os.path.join(BIN, n))
          and re.search(r'worktree["\', ]+(add|remove|prune)', open(os.path.join(BIN, n), encoding="utf-8", errors="replace").read())]
check("W12 and no other script changes worktrees at all", others == [], others)
orch_src = open(ORCH, encoding="utf-8").read()
check("W12 the orchestrator adds its step and integration worktrees through worktree_add",
      orch_src.count("worktree_add(_git, top, ") == 2 and '"worktree", "add"' not in orch_src)

# ---------------- W13: many at once, for real ----------------
print("=== W13 six children's worktrees added together and removed, round after round ===")
repo, head, old = mkrepo()
lost, rounds, stop = [], 0, time.time() + 4.0
while time.time() < stop:
    rounds += 1
    base = tempfile.mkdtemp(prefix="round_", dir=root)

    def one(i, base=base, r=rounds):
        wt_i = os.path.join(base, str(i), "wt")
        os.makedirs(os.path.dirname(wt_i))
        rc_i, e_i = plib.worktree_add(REAL_GIT, repo, wt_i, head, "pervio/wf-%d/dispatch/fanout/work/%d" % (r, i))
        if rc_i != 0:
            lost.append(e_i)
            return
        with plib.WorktreeTurn(REAL_GIT, repo):
            if REAL_GIT(repo, "worktree", "remove", "--force", wt_i)[0] != 0:
                lost.append("remove")
    ts = [threading.Thread(target=one, args=(i,)) for i in range(6)]
    [t.start() for t in ts]
    [t.join() for t in ts]
    shutil.rmtree(base, ignore_errors=True)
check("W13 none lost in %d rounds" % rounds, lost == [], lost[:3])
check("W13 and nothing left registered", len(listed(repo)) == 1, listed(repo))

# ---------------- W14: a fan-out child that cannot start says why ----------------
print("=== W14 a fan-out: the child whose branch is someone's fails with git's words, the others run ===")
home = tempfile.mkdtemp(prefix="home_", dir=root)
repo, head, old = mkrepo()
env = dict(os.environ, HOME=home, PATH=SHIM + ":" + os.environ.get("PATH", ""))
env.pop("PERVIO_CHILD_TIMEOUT", None)
items = "Here are the items:\n" + "\n".join("%d. %s" % (i + 1, json.dumps({"text": "r%d" % i})) for i in range(3))
spec = {"name": "wt", "dir": repo, "steps": [
    {"id": "make", "backend": "claude", "perm": "plan", "prompt": "make a list\nSHIM:" + json.dumps({"text": items, "sleep": 2})},
    {"id": "work", "backend": "claude", "perm": "plan", "fanout": {"over": "{{make.output}}", "split": "numbered", "as": "item"},
     "prompt": "process\nSHIM:{{item}}"}]}
p = subprocess.run([sys.executable, ORCH, "start", "--spec-b64", base64.b64encode(json.dumps(spec).encode()).decode()], env=env, capture_output=True, text=True)
wf = json.loads(p.stdout)["wfId"] if p.returncode == 0 else ""
# While the first step is still running: the second child's branch, already there and somewhere else.
theirs = "pervio/wf-%s/dispatch/fanout/work/1" % wf
made = g(repo, "branch", theirs, old)[0] == 0
led = {}
for _ in range(240):
    q = subprocess.run([sys.executable, ORCH, "status", "--wf", wf], env=env, capture_output=True, text=True)
    led = json.loads(q.stdout) if q.returncode == 0 else {}
    if led.get("status") in ("done", "failed"):
        break
    time.sleep(0.25)
work = next((s for s in led.get("steps", []) if s["id"] == "work"), {})
out = work.get("output") or ""
check("W14 the branch was put there before the fan-out began", bool(wf) and made, p.stderr[-200:])
check("W14 two of three ran, and the step is done", led.get("status") == "done" and work.get("fanoutOk") == 2 and work.get("fanoutFail") == 1
      and "[1] OK\nr0" in out and "[3] OK\nr2" in out, out)
check("W14 the one that could not start says so in git's words, on one line",
      re.search(r"^\[2\] FAIL: start_failed: worktree: .*a branch named '%s' already exists" % re.escape(theirs), out, re.M) is not None, out)
check("W14 their branch is where they left it", g(repo, "rev-parse", theirs)[1] == old)
subprocess.run([sys.executable, ORCH, "delete", "--wf", wf], env=env, capture_output=True)
check("W14 deleting the run leaves no worktree registered", len(listed(repo)) == 1, listed(repo))

shutil.rmtree(root, ignore_errors=True)
ok = all(results)
print("\n=== worktrees: the turn and the retry: %s (%d/%d) ===" % ("ALL PASS ✅" if ok else "FAILURES ❌", sum(results), len(results)))
sys.exit(0 if ok else 1)
