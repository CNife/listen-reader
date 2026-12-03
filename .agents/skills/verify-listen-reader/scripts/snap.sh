#!/usr/bin/env bash
set -euo pipefail

SKILL_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=lib.sh
. "$SKILL_DIR/scripts/lib.sh"

if ! load_session; then
  printf 'ERROR: 没有当前验证会话；先运行 up.sh\n' >&2
  exit 1
fi

label="${1:-snap}"
shift || true
note=""
if [ "${1:-}" = "--note" ]; then
  note="${2:-}"
fi

safe="$(printf '%s' "$label" | tr -c 'A-Za-z0-9._-' '_')"
seq_no="$(find "$RUN_DIR" -maxdepth 1 -type d -name '[0-9][0-9][0-9]-*' 2>/dev/null | wc -l)"
seq_no=$((seq_no + 1))
dir="$(printf '%s/%03d-%s' "$RUN_DIR" "$seq_no" "$safe")"
mkdir -p "$dir"

"$HS" --device "$SERIAL" see "$dir/screen.png" > "$dir/screen.log" 2>&1 || true
"$HS" --device "$SERIAL" ui > "$dir/ui.txt" 2>&1 || true
adb -s "$SERIAL" logcat -d -s ListenReaderDebug:I > "$dir/debug.log" 2>/dev/null || true
state_json > "$dir/state.json" 2>/dev/null || true
curl -sf --max-time 2 "http://127.0.0.1:$MOCK_PORT/healthz" > "$dir/healthz.json" 2>/dev/null || true
printf '%s\n' "$note" > "$dir/note.txt"

printf '%s\n' "$dir"
