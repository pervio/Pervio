# ios/Tests/Fixtures

Generated — do NOT edit by hand.

    python3 server/tests/export_fixtures.py

Every *.json here, and every events/antigravity-*.jsonl, is the verbatim stdout of
one real server command, run against a throwaway $HOME built by that script (see
its header for the normalizations and the single stubbed boundary). (The other
files under events/ are a different thing: copies of server/tests/corpus, kept
by capture_corpus.py.) `bash server/tests/run_all.sh` re-exports and
fails if anything drifted, so a server-side shape change shows up as a red test
instead of a silently stale fixture.

| fixture | produced by | notes |
| --- | --- | --- |
| `projects.json` | `pervio-sessions projects` |  |
| `home.json` | `pervio-sessions home --dir /home/pervio --top 3 --per 3 --limit 10` | the folders under the default folder (itself excluded), each with its newest rows, + the default folder's own chats |
| `sessions-list.json` | `pervio-sessions list --dir /home/pervio/app` | two claude sessions + one codex thread for the same cwd |
| `transcript.json` | `pervio-sessions transcript --dir /home/pervio/app --session 1a2b3c4d-0000-4000-8000-00000000aaaa` |  |
| `transcript-codex.json` | `pervio-sessions transcript --dir /home/pervio/app --session 0199c0de-0000-4000-8000-00000000cccc --limit 60 --backend codex` | a saved Codex reply: its words in `text`, and an EMPTY `blocks` — a phone must show the words |
| `search.json` | `pervio-sessions search --query pervio --limit 30` | cross-project, claude + codex |
| `usage.json` | `pervio-sessions usage` | urlopen stubbed with the endpoint's response shape; scoped pool included |
| `templates.json` | `pervio-orchestrate templates list` | bare spec + market wrapper + playbook + a broken file |
| `archives.json` | `pervio-orchestrate archives list` | schedule-sourced publication (with the schedule join) + a publish-step one |
| `schedules.json` | `pervio-orchestrate schedule list` | PERVIO_TICK_NOW=2026-08-01T09:00, TZ=UTC |
| `runs-list.json` | `pervio-run list` | one done, one running, one failed |
| `serverfs-ls.json` | `SSHService.serverFsScript: ls <dir>` | the app's own wire command over the embedded script |
| `serverfs-ls-missing.json` | `SSHService.serverFsScript: ls <missing path>` | in-band {"error": …}, not a thrown connection failure |
| `serverfs-file.json` | `SSHService.serverFsScript: file <text file>` |  |
| `serverfs-file-fffd.json` | `SSHService.serverFsScript: file <name containing U+FFFD>` | a REAL U+FFFD in the name — addressable; see the R12 note in DecodingTests |
| `serverfs-file-binary.json` | `SSHService.serverFsScript: file <binary file>` | in-band {"error": "binary"} |
| `transcript-antigravity.json` | `pervio-sessions transcript --dir <proj> --session <id> --backend antigravity` | a real agy turn's record: seven model requests folded into one turn, tool rows with the live ids |
| `events/antigravity-text.jsonl` | `pervio-antigravity-stream < server/tests/antigravity/text.first.stream.jsonl` | a plain answer; six retries of the model service said as thinking text |
| `events/antigravity-tools.jsonl` | `pervio-antigravity-stream < server/tests/antigravity/tools.main.stream.jsonl` | TodoWrite / Read / Bash / Write / Edit rows; the result is the last step's text |
| `events/antigravity-denied.jsonl` | `pervio-antigravity-stream < server/tests/antigravity/denied.main.stream.jsonl` | a refused command: the row fails, the turn is an error that says why |
| `events/antigravity-plan.jsonl` | `pervio-antigravity-stream < server/tests/antigravity/plan.main.stream.jsonl` | the plan file as ExitPlanMode, the text the phone's plan sheet shows |
| `events/antigravity-subagent.jsonl` | `pervio-antigravity-stream < server/tests/antigravity/subagent.main.stream.jsonl` | a sub-agent: a Task row, task_started, task_notification with its report |

Last regenerated: 2026-12-07 (informational — the freshness check compares the *.json fixtures only).
