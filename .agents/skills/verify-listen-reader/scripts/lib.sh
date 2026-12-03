#!/usr/bin/env bash
set -euo pipefail

SKILL_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
REPO_ROOT="$(cd "$SKILL_DIR/../../.." && pwd)"

PKG="com.cnife.listenreader.nmtest"
MAIN_ACTIVITY="com.cnife.listenreader.MainActivity"
APP_SUFFIX=".nmtest"
AVD_NAME="nmtest"
MOCK_PORT="${LR_MOCK_PORT:-18080}"
LOCK_FILE="${LR_LOCK_FILE:-/tmp/listen-reader-emu.lock}"
LOCK_OWNER="${LOCK_FILE}.owner"
LOCK_TTL=86400
EVIDENCE_ROOT="$REPO_ROOT/app/build/verification"
CURRENT_RUN_FILE="$EVIDENCE_ROOT/.current-run"
SAMPLE_PATH="/sdcard/Download/lr-verify-sample.txt"
ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
EMULATOR_BIN="$ANDROID_HOME/emulator/emulator"
HS="${HS:-hs}"
DEBUG_ACTION="com.cnife.listenreader.DEBUG_CONTROL"

SERIAL="${SERIAL:-}"
RUN_ID="${RUN_ID:-}"
RUN_DIR="${RUN_DIR:-}"
EMU_PID="${EMU_PID:-}"
EMU_STARTED="${EMU_STARTED:-0}"
MOCK_PID="${MOCK_PID:-}"
MOCK_STARTED="${MOCK_STARTED:-0}"
REVERSE_ADDED="${REVERSE_ADDED:-0}"
INSTALLED="${INSTALLED:-0}"
SAMPLE_PUSHED="${SAMPLE_PUSHED:-0}"
AIRPLANE_PRIOR="${AIRPLANE_PRIOR:-}"
AIRPLANE_SET="${AIRPLANE_SET:-0}"
LOCK_HOLDER_PID="${LOCK_HOLDER_PID:-}"

die() {
  printf 'ERROR: %s\n' "$*" >&2
  exit 1
}

log() {
  printf '[%s] %s\n' "$(date +%H:%M:%S)" "$*"
}

need_cmd() {
  local missing=0 cmd
  for cmd in "$@"; do
    command -v "$cmd" >/dev/null 2>&1 || {
      printf 'ERROR: 缺少命令 %s\n' "$cmd" >&2
      missing=1
    }
  done
  [ "$missing" = 0 ] || exit 1
}

session_path() {
  if [ -n "${SESSION_FILE:-}" ]; then
    printf '%s\n' "$SESSION_FILE"
    return 0
  fi
  [ -f "$CURRENT_RUN_FILE" ] || return 1
  local dir
  dir="$(cat "$CURRENT_RUN_FILE")"
  [ -n "$dir" ] && [ -f "$dir/session.env" ] || return 1
  printf '%s\n' "$dir/session.env"
}

load_session() {
  local file
  file="$(session_path)" || return 1
  # shellcheck disable=SC1090
  . "$file"
  SESSION_FILE="$file"
  RUN_DIR="${RUN_DIR:-$(dirname "$file")}"
  return 0
}

save_session() {
  [ -n "${RUN_DIR:-}" ] || return 1
  local file="$RUN_DIR/session.env"
  {
    printf 'RUN_ID=%s\n' "$RUN_ID"
    printf 'RUN_DIR=%s\n' "$RUN_DIR"
    printf 'SERIAL=%s\n' "$SERIAL"
    printf 'EMU_PID=%s\n' "$EMU_PID"
    printf 'EMU_STARTED=%s\n' "$EMU_STARTED"
    printf 'MOCK_PID=%s\n' "$MOCK_PID"
    printf 'MOCK_STARTED=%s\n' "$MOCK_STARTED"
    printf 'REVERSE_ADDED=%s\n' "$REVERSE_ADDED"
    printf 'INSTALLED=%s\n' "$INSTALLED"
    printf 'SAMPLE_PUSHED=%s\n' "$SAMPLE_PUSHED"
    printf 'AIRPLANE_PRIOR=%s\n' "$AIRPLANE_PRIOR"
    printf 'AIRPLANE_SET=%s\n' "$AIRPLANE_SET"
    printf 'LOCK_HOLDER_PID=%s\n' "$LOCK_HOLDER_PID"
    printf 'MOCK_PORT=%s\n' "$MOCK_PORT"
    printf 'PKG=%s\n' "$PKG"
  } > "$file"
}

adb_do() {
  [ -n "${SERIAL:-}" ] || die "SERIAL 未设置，先运行 up.sh"
  adb -s "$SERIAL" "$@"
}

port_listener_pid() {
  local port="$1"
  ss -lptnH "sport = :$port" 2>/dev/null |
    sed -n 's/.*pid=\([0-9][0-9]*\).*/\1/p' |
    head -n 1
}

port_is_busy() {
  [ -n "$(ss -lptnH "sport = :$1" 2>/dev/null)" ]
}

pid_cmdline() {
  tr '\0' ' ' < "/proc/$1/cmdline" 2>/dev/null || true
}

lock_owner_text() {
  if [ -f "$LOCK_OWNER" ]; then
    tr '\n' ' ' < "$LOCK_OWNER"
  else
    local pids
    pids="$(lsof -t -- "$LOCK_FILE" 2>/dev/null | tr '\n' ' ' || true)"
    printf 'pid=%s' "${pids:-unknown}"
  fi
}

lock_is_busy() {
  (
    exec 8>"$LOCK_FILE"
    flock -n 8
  ) 2>/dev/null && return 1 || return 0
}

acquire_lock() {
  exec 9>"$LOCK_FILE"
  if ! flock -n 9; then
    printf 'ERROR: 另一个实例在跑，锁 %s 被占用（%s）\n' "$LOCK_FILE" "$(lock_owner_text)" >&2
    exit 75
  fi
  setsid sleep "$LOCK_TTL" 9>&9 >/dev/null 2>&1 </dev/null &
  LOCK_HOLDER_PID=$!
  printf 'run=%s\nworktree=%s\npid=%s\nstarted=%s\n' \
    "${RUN_ID:-unknown}" "$REPO_ROOT" "$LOCK_HOLDER_PID" "$(date -Is)" > "$LOCK_OWNER"
}

release_lock() {
  [ -n "${LOCK_HOLDER_PID:-}" ] || return 0
  if [ -n "${LOCK_HOLDER_PID:-}" ] && kill -0 "$LOCK_HOLDER_PID" 2>/dev/null; then
    local cmd
    cmd="$(pid_cmdline "$LOCK_HOLDER_PID")"
    case "$cmd" in
      sleep*) kill "$LOCK_HOLDER_PID" 2>/dev/null || true ;;
    esac
  fi
  rm -f "$LOCK_OWNER" 2>/dev/null || true
  local i
  for i in $(seq 1 20); do
    lock_is_busy || break
    sleep 0.1
  done
}

broadcast_cmd() {
  local cmd="$1"
  shift
  adb_do logcat -c >/dev/null 2>&1 || true
  adb_do shell am broadcast -a "$DEBUG_ACTION" -p "$PKG" --es cmd "$cmd" "$@" >/dev/null 2>&1 || return 1
  local i line
  for i in $(seq 1 50); do
    line="$(adb_do logcat -d -s ListenReaderDebug:I 2>/dev/null |
      grep -F "\"cmd\":\"$cmd\"" | tail -n 1 || true)"
    if [ -n "$line" ]; then
      printf '%s\n' "${line#*ListenReaderDebug: }"
      return 0
    fi
    sleep 0.2
  done
  return 1
}

state_json() {
  broadcast_cmd dump_state
}

state_value() {
  local expr="$1" json
  json="$(state_json)" || return 1
  printf '%s' "$json" | jq -r "$expr" 2>/dev/null
}

wait_for() {
  local timeout="$1"
  shift
  local deadline=$((SECONDS + timeout))
  while :; do
    if "$@"; then
      return 0
    fi
    [ "$SECONDS" -lt "$deadline" ] || return 1
    sleep 1
  done
}

wait_state_value() {
  local expr="$1" expected="$2" timeout="$3"
  wait_for "$timeout" state_equals "$expr" "$expected"
}

state_equals() {
  local actual
  actual="$(state_value "$1")" || return 1
  [ "$actual" = "$2" ]
}

stop_mock() {
  [ "${MOCK_STARTED:-0}" = 1 ] || return 0
  [ -n "${MOCK_PID:-}" ] || return 0
  local cmd i
  if kill -0 "$MOCK_PID" 2>/dev/null; then
    cmd="$(pid_cmdline "$MOCK_PID")"
    case "$cmd" in
      *"$REPO_ROOT/scripts/mock-server.py"*) kill "$MOCK_PID" 2>/dev/null || true ;;
      *) return 0 ;;
    esac
  fi
  for i in $(seq 1 20); do
    kill -0 "$MOCK_PID" 2>/dev/null || break
    sleep 0.2
  done
  if kill -0 "$MOCK_PID" 2>/dev/null; then
    kill -9 "$MOCK_PID" 2>/dev/null || true
  fi
  MOCK_STARTED=0
  MOCK_PID=""
}

stop_emulator() {
  [ "${EMU_STARTED:-0}" = 1 ] || return 0
  local i
  if [ -n "${SERIAL:-}" ] && adb -s "$SERIAL" get-state >/dev/null 2>&1; then
    adb -s "$SERIAL" emu kill >/dev/null 2>&1 || true
    for i in $(seq 1 30); do
      adb devices | grep -q "^$SERIAL" || break
      sleep 1
    done
  fi
  if [ -n "${EMU_PID:-}" ] && kill -0 "$EMU_PID" 2>/dev/null; then
    local cmd
    cmd="$(pid_cmdline "$EMU_PID")"
    case "$cmd" in
      *emulator*|*qemu*)
        kill "$EMU_PID" 2>/dev/null || true
        sleep 1
        kill -9 "$EMU_PID" 2>/dev/null || true
        ;;
    esac
  fi
  EMU_STARTED=0
  EMU_PID=""
}

remove_reverse() {
  [ "${REVERSE_ADDED:-0}" = 1 ] || return 0
  [ -n "${SERIAL:-}" ] || return 0
  adb -s "$SERIAL" reverse --remove "tcp:$MOCK_PORT" >/dev/null 2>&1 || true
  REVERSE_ADDED=0
}

restore_airplane() {
  [ "${AIRPLANE_SET:-0}" = 1 ] || return 0
  [ -n "${SERIAL:-}" ] || return 0
  local target=disable
  [ "${AIRPLANE_PRIOR:-}" = "enabled" ] && target=enable
  adb -s "$SERIAL" shell cmd connectivity airplane-mode "$target" >/dev/null 2>&1 || true
  AIRPLANE_SET=0
}

teardown_session() {
  local keep_device="${1:-0}"
  if [ "$keep_device" != 1 ] && [ -n "${SERIAL:-}" ]; then
    if adb -s "$SERIAL" get-state >/dev/null 2>&1; then
      adb -s "$SERIAL" shell am force-stop "$PKG" >/dev/null 2>&1 || true
      if [ "${SAMPLE_PUSHED:-0}" = 1 ]; then
        adb -s "$SERIAL" shell rm -f "$SAMPLE_PATH" >/dev/null 2>&1 || true
        SAMPLE_PUSHED=0
      fi
      restore_airplane
      remove_reverse
      if [ "${INSTALLED:-0}" = 1 ]; then
        adb -s "$SERIAL" uninstall "$PKG" >/dev/null 2>&1 || true
        INSTALLED=0
      fi
    fi
  fi
  stop_mock
  stop_emulator
  release_lock
}
