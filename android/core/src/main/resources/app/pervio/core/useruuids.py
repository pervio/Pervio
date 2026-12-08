import glob, json, os, sys
sid = sys.argv[1]
cands = glob.glob(os.path.join(os.path.expanduser("~"), ".claude", "projects", "*", sid + ".jsonl"))
out = []
if cands:
    fp = max(cands, key=os.path.getmtime)
    with open(fp, "r", errors="replace") as f:
        for line in f:
            s = line.strip()
            if not s:
                continue
            try:
                o = json.loads(s)
            except ValueError:
                continue
            if not isinstance(o, dict) or o.get("type") != "user":
                continue
            if o.get("parent_tool_use_id") or o.get("isSidechain"):
                continue
            m = o.get("message")
            c = m.get("content") if isinstance(m, dict) else None
            if isinstance(c, list):
                if c and all(isinstance(b, dict) and b.get("type") == "tool_result" for b in c):
                    continue
                text = "".join(b.get("text", "") for b in c if isinstance(b, dict) and b.get("type") == "text")
            elif isinstance(c, str):
                text = c
            else:
                continue
            text = text.strip()
            if not text or text.startswith("<"):
                continue
            u = o.get("uuid")
            if isinstance(u, str) and u:
                out.append({"uuid": u, "text": text[:2000]})
print(json.dumps(out))