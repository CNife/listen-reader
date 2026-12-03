#!/usr/bin/env bash
set -euo pipefail

SKILL_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=lib.sh
. "$SKILL_DIR/scripts/lib.sh"
set +e

READY=1
ok() { printf 'ok   %-22s %s\n' "$1" "$2"; }
warn() { READY=0; printf 'warn %-22s %s\n' "$1" "$2"; }
fail() { READY=0; printf 'FAIL %-22s %s\n' "$1" "$2"; }

printf 'listen-reader verification doctor\n'
printf 'time     %s\n' "$(date -Is)"
printf 'worktree %s\n' "$REPO_ROOT"

SESSION_LOADED=0
if load_session; then
  SESSION_LOADED=1
fi

for tool in adb flock ss jq curl python3 "$HS"; do
  if command -v "$tool" >/dev/null 2>&1; then
    ok tool "$tool → $(command -v "$tool")"
  else
    fail tool "缺少 $tool"
  fi
done

if [ -x "$EMULATOR_BIN" ]; then
  ok emulator "$EMULATOR_BIN"
else
  fail emulator "找不到 $EMULATOR_BIN"
fi
if [ -f "$HOME/.android/avd/$AVD_NAME.ini" ]; then
  ok avd "$AVD_NAME → $(sed -n 's/^path=//p' "$HOME/.android/avd/$AVD_NAME.ini")"
else
  fail avd "找不到 $HOME/.android/avd/$AVD_NAME.ini"
fi

if [ -f "$LOCK_OWNER" ] || [ -e "$LOCK_FILE" ]; then
  if lock_is_busy; then
    owner_run="$(sed -n 's/^run=//p' "$LOCK_OWNER" 2>/dev/null | head -n 1)"
    owner_pid="$(sed -n 's/^pid=//p' "$LOCK_OWNER" 2>/dev/null | head -n 1)"
    if [ "$SESSION_LOADED" = 1 ] && [ -n "${LOCK_HOLDER_PID:-}" ] && [ "$owner_pid" = "$LOCK_HOLDER_PID" ]; then
      ok lock "本会话持有（holder pid $owner_pid）"
    elif [ "$SESSION_LOADED" = 1 ] && [ "$owner_run" = "${RUN_ID:-}" ]; then
      ok lock "本会话持有（run $owner_run）"
    else
      fail lock "另一个实例在跑：$(lock_owner_text)"
    fi
  else
    if [ "$SESSION_LOADED" = 1 ]; then
      warn lock "会话存在但锁空闲（holder pid ${LOCK_HOLDER_PID:-?} 已退出）"
    else
      ok lock "空闲（$LOCK_FILE）"
    fi
  fi
else
  ok lock "空闲（$LOCK_FILE 尚未创建）"
fi

mapfile -t devices < <(adb devices 2>/dev/null | awk 'NR > 1 && NF >= 2 { print $1, $2 }')
if [ "${#devices[@]}" -eq 0 ]; then
  warn device "没有设备；up.sh 会启动 $AVD_NAME"
else
  for entry in "${devices[@]}"; do
    serial="${entry%% *}"
    state="${entry##* }"
    if [ "$state" = "device" ]; then
      booted="$(adb -s "$serial" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')"
      avd="$(adb -s "$serial" emu avd name 2>/dev/null | head -n 1 | tr -d '\r')"
      ok device "$serial state=$state boot=${booted:-?} avd=${avd:-非模拟器}"
      [ "${avd:-}" = "$AVD_NAME" ] || warn device "$serial 的 AVD 不是 $AVD_NAME"
    else
      warn device "$serial state=$state"
    fi
  done
fi

SERIAL="${SERIAL:-}"
if [ -z "$SERIAL" ] && [ "${#devices[@]}" -eq 1 ]; then
  SERIAL="${devices[0]%% *}"
fi

if [ -z "$SERIAL" ] || ! adb -s "$SERIAL" get-state >/dev/null 2>&1; then
  warn package "没有可用设备，跳过包检查"
  warn mock "没有可用设备，跳过 mock 与 reverse 检查"
else
  if adb -s "$SERIAL" shell pm list packages 2>/dev/null | grep -q "^package:$PKG$"; then
    version="$(adb -s "$SERIAL" shell dumpsys package "$PKG" 2>/dev/null | sed -n 's/^ *versionName=//p' | head -n 1)"
    ok package "$PKG 已安装 versionName=${version:-?}"
  else
    warn package "$PKG 未安装"
  fi

  if port_is_busy "$MOCK_PORT"; then
    mock_pid="$(port_listener_pid "$MOCK_PORT")"
    mock_cmd="$(pid_cmdline "${mock_pid:-0}")"
    health="$(curl -sf --max-time 2 "http://127.0.0.1:$MOCK_PORT/healthz" 2>/dev/null)"
    if [ -n "$health" ]; then
      if [ "$SESSION_LOADED" = 1 ] && [ "${mock_pid:-}" = "${MOCK_PID:-}" ]; then
        ok mock "本会话启动 pid=$mock_pid $health"
      else
        ok mock "pid=${mock_pid:-?} $health"
      fi
    else
      fail mock "端口 $MOCK_PORT 有监听但没有 /healthz：$mock_cmd"
    fi
  else
    warn mock "端口 $MOCK_PORT 没有监听"
  fi

  reverse_list="$(adb -s "$SERIAL" reverse --list 2>/dev/null | grep -F "tcp:$MOCK_PORT" || true)"
  if [ -n "$reverse_list" ]; then
    ok reverse "$reverse_list"
  else
    warn reverse "缺少 adb reverse tcp:$MOCK_PORT"
  fi

  if adb -s "$SERIAL" shell am broadcast -a "$DEBUG_ACTION" -p "$PKG" --es cmd dump_state >/dev/null 2>&1; then
    state="$(state_json)"
    if [ -n "$state" ]; then
      ok state "$(printf '%s' "$state" | jq -r '"library.isLoading=\(.library.isLoading) items=\(.library.itemCount) player=\(.player.title) segs=\(.player.segmentCount)"' 2>/dev/null)"
      ok endpoints "$(printf '%s' "$state" | jq -r '"stepfun=\(.stepFunEndpoint) update=\(.updateEndpoint)"' 2>/dev/null)"
      if [ "$(printf '%s' "$state" | jq -r '.library.isLoading' 2>/dev/null)" = "false" ]; then
        ok ready "dump_state.library.isLoading=false"
      else
        warn ready "library 仍在加载"
      fi
    else
      fail state "收到了广播但读不到 dump_state（看 logcat -s ListenReaderDebug:I）"
    fi
  else
    warn state "应用未响应 dump_state（可能没在运行）"
  fi

  hs_out="$("$HS" --device "$SERIAL" ui 2>&1)"
  if printf '%s' "$hs_out" | grep -qF "听我读"; then
    ok hs "hs ui 能看到资料库（听我读）"
  elif printf '%s' "$hs_out" | grep -q "no forwarded daemon"; then
    warn hs "hs 未连接 $SERIAL；先在驱动前运行 hs use"
  else
    warn hs "hs ui 看不到 听我读（应用可能不在前台）"
  fi
fi

if [ -n "${RUN_DIR:-}" ] && [ -d "$RUN_DIR" ]; then
  ok evidence "$RUN_DIR（$(find "$RUN_DIR" -type f | wc -l | tr -d ' ') 个文件）"
else
  latest="$(ls -1dt "$EVIDENCE_ROOT"/*/ 2>/dev/null | head -n 1)"
  if [ -n "$latest" ]; then
    ok evidence "无当前会话；最近一次 $(basename "$latest")（$(find "$latest" -type f | wc -l | tr -d ' ') 个文件）"
  else
    ok evidence "$EVIDENCE_ROOT（本次还没有 run 目录）"
  fi
fi

if [ "$READY" = 1 ]; then
  printf 'VERDICT: ready\n'
  exit 0
fi
printf 'VERDICT: not-ready\n'
exit 1
