# server/tests/antigravity — what a real `agy` printed and wrote

Recordings of the Antigravity CLI (`agy` 1.5.25) on a signed-in computer, 2026-12-07,
and nothing hand-written: each `*.stream.jsonl` is the stdout of one
`agy -p … --output-format stream-json` turn, each `*.record.jsonl` the conversation's
record agy left on disk (`~/.gemini/antigravity-cli/brain/<id>/.system_generated/logs/transcript_full.jsonl`),
and `plan.plan.md` the plan file a `--mode plan` turn wrote. `server/tests/test_antigravity.py`
rebuilds agy's store from them in a throwaway home and drives the shipping code with it;
the test suite never runs an agent.

| case | the turn | what it is here to hold |
| --- | --- | --- |
| `text.first` / `text.resumed` + `text.main` record | a one-line answer, then a second turn with `--conversation` and `--model` | text as deltas; six `error_message` steps (the model service refusing, agy retrying) that carry no text on the stream; `init.model` only when a model was asked for; `duration_seconds` counting from the conversation's start |
| `tools` | read, run, write, edit, search, with `--dangerously-skip-permissions` | the tool names a stream uses (`read_file`, `run_command`, `write_file`, `edit_file`, `update_steps`), their capitalised parameters, a command's framed output, several answer steps in one turn |
| `exit1` | a command that exits 1, default permissions | the framed non-zero exit; a write inside the project that default permissions let through |
| `denied` | a command that has to leave agy's sandbox, default permissions | a tool step ending in state `ERROR`; the turn ending there with an empty `response`, `denied_actions` and exit 0 |
| `plan` + `plan.plan.md` | `--mode plan` | the plan written to a file of agy's own; `/plan ` put in front of the person's words in the record |
| `subagent` (`main` and `sub` records) | a web search and one `invoke_subagent` | a `subagent` step and its `subagent_info`; the sub-agent's report arriving as a `SYSTEM_MESSAGE` row naming its sender; the sub-agent's own conversation |
| `errors.model` / `errors.conversation` | an unknown `--model`, an unknown `--conversation` | an error as a lone `result` event, exit 1 |

They were captured by hand, not by `capture_corpus.py` (which records Claude and Codex
through `pervio-chat`, and whose corpus the iOS tests mirror): what the translator reads is
agy's own stdout, before `pervio-chat` has turned it into Claude's shape. To record again,
run the turns in a scratch folder and pass their output through `redact.py` here — its
header gives the command and the redaction rules (the scratch folder, the home folder, the
user name, the host name, ids and the local UTC offset are replaced; a leak scan refuses to
write a file that still carries one). One thing is not byte-for-byte: where an answer's
pieces split a redacted path, the pieces of that step are re-cut (the header says how).

Seen in the same session and not recorded as a file: not signed in (`{"event":"result",
"result":{"status":"ERROR","error":"authentication failed or timed out",…}}`, exit 1 —
the line is in `test_chat.py`); a flag agy does not know (exit 2, nothing on stdout, the
reason and then the usage text on stderr); `--model X --effort Y` with a different effort
than the id's ("conflicts with --effort=high").
