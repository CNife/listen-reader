#!/usr/bin/env bash
set -euo pipefail

SKILL_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=lib.sh
. "$SKILL_DIR/scripts/lib.sh"

if ! load_session; then
  printf 'ERROR: 没有当前验证会话；先运行 %s/scripts/up.sh\n' "$SKILL_DIR" >&2
  exit 1
fi

printf 'RUN_ID=%q\n' "$RUN_ID"
printf 'RUN_DIR=%q\n' "$RUN_DIR"
printf 'EVIDENCE_DIR=%q\n' "$RUN_DIR"
printf 'SERIAL=%q\n' "$SERIAL"
printf 'PKG=%q\n' "$PKG"
printf 'MOCK_PORT=%q\n' "$MOCK_PORT"
printf 'MOCK_URL=%q\n' "http://127.0.0.1:$MOCK_PORT"
printf 'ADB=%q\n' "adb -s $SERIAL"
printf 'HS=%q\n' "$HS"
printf 'DEVICE=%q\n' "$SERIAL"
