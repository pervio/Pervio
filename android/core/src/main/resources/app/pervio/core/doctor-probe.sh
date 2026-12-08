/bin/sh <<'PERVIO_PROBE'
find_cli() {
  p="$(command -v "$1" 2>/dev/null)"
  if [ -z "$p" ]; then
    for c in "$HOME/.local/bin/$1" /opt/homebrew/bin/"$1" /usr/local/bin/"$1" \
             "$HOME/.npm-global/bin/$1" "$HOME/.bun/bin/$1" /snap/bin/"$1" \
             "$HOME/.volta/bin/$1" "$HOME/.yarn/bin/$1" "$HOME/.cargo/bin/$1" \
             "$HOME/Library/pnpm/$1" /opt/local/bin/"$1" "$HOME/.claude/local/$1" \
             "$HOME"/.nvm/versions/node/*/bin/"$1" "$HOME"/.local/share/fnm/node-versions/*/installation/bin/"$1" \
             "$HOME"/.fnm/node-versions/*/installation/bin/"$1"; do
      [ -x "$c" ] && p="$c"
    done
  fi
  if [ -z "$p" ]; then
    p="$("${SHELL:-/bin/zsh}" -lic "command -v $1" 2>/dev/null </dev/null | tail -n 1)"
    case "$p" in /*) [ -x "$p" ] || p="" ;; *) p="" ;; esac
  fi
  printf '%s' "$p"
}
echo "CLAUDE=$(find_cli claude)"
echo "CODEX=$(find_cli codex)"
cur="$(find_cli agent)"; [ -n "$cur" ] || cur="$(find_cli cursor-agent)"
echo "CURSOR=$cur"
echo "ANTIGRAVITY=$(find_cli agy)"
echo "CREDS=$( { [ -s "$HOME/.claude/.credentials.json" ] || [ -s "$HOME/.claude.json" ]; } && echo yes || echo no)"
echo "PYTHON=$(command -v python3)"
echo "SCRIPTS=$( [ -s "$HOME/.pervio/bin/.pervio-rev" ] && echo yes || echo no)"
PERVIO_PROBE