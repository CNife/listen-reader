#!/usr/bin/env bash
set -euo pipefail

SKILL_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=lib.sh
. "$SKILL_DIR/scripts/lib.sh"

if ! load_session; then
  printf 'ERROR: 没有当前验证会话；先运行 up.sh\n' >&2
  exit 1
fi

state_json
