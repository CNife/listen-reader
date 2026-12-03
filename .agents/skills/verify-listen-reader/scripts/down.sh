#!/usr/bin/env bash
set -euo pipefail

SKILL_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=lib.sh
. "$SKILL_DIR/scripts/lib.sh"

if ! load_session; then
  printf '没有本 worktree 的验证会话记录（%s 不存在）。\n' "$CURRENT_RUN_FILE"
  printf '若进程仍在，先用 doctor.sh 确认锁与端口归属，不要按模式 pkill。\n'
  exit 0
fi

printf '清理 run %s（证据保留在 %s）\n' "${RUN_ID:-?}" "$RUN_DIR"

if [ -n "${SERIAL:-}" ] && adb -s "$SERIAL" get-state >/dev/null 2>&1; then
  adb -s "$SERIAL" shell am force-stop "$PKG" >/dev/null 2>&1 || true
  if [ "${SAMPLE_PUSHED:-0}" = 1 ]; then
    adb -s "$SERIAL" shell rm -f "$SAMPLE_PATH" >/dev/null 2>&1 || true
    SAMPLE_PUSHED=0
    printf 'ok   sample               已移除 %s\n' "$SAMPLE_PATH"
  fi
  if [ "${AIRPLANE_SET:-0}" = 1 ]; then
    prior="${AIRPLANE_PRIOR:-disabled}"
    restore_airplane
    printf 'ok   airplane             已恢复为 %s\n' "$prior"
  fi
  reverse_added="${REVERSE_ADDED:-0}"
  remove_reverse
  if [ "$reverse_added" = 1 ]; then
    printf 'ok   reverse              已回滚 tcp:%s（未动其他映射）\n' "$MOCK_PORT"
  else
    printf 'ok   reverse              保留原有 tcp:%s 映射\n' "$MOCK_PORT"
  fi
  if [ "${INSTALLED:-0}" = 1 ]; then
    adb -s "$SERIAL" uninstall "$PKG" >/dev/null 2>&1 || true
    INSTALLED=0
    printf 'ok   package              已卸载 %s\n' "$PKG"
  fi
else
  printf 'warn device               %s 不可达，跳过包/reverse/飞行模式回滚\n' "${SERIAL:-?}"
fi

if [ "${MOCK_STARTED:-0}" = 1 ]; then
  stop_mock
  printf 'ok   mock                 已停止本次启动的 mock\n'
fi

if [ "${EMU_STARTED:-0}" = 1 ]; then
  stop_emulator
  printf 'ok   emulator             已停止本次启动的 %s\n' "$AVD_NAME"
else
  printf 'ok   emulator             复用的设备保持运行\n'
fi

release_lock
printf 'ok   lock                 已释放 %s\n' "$LOCK_FILE"
rm -f "$CURRENT_RUN_FILE"
printf '%s\n' "$RUN_DIR" > "$EVIDENCE_ROOT/.last-run"
save_session
printf 'done 证据仍保留在 %s\n' "$RUN_DIR"
