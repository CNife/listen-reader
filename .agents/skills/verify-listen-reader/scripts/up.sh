#!/usr/bin/env bash
set -euo pipefail

SKILL_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=lib.sh
. "$SKILL_DIR/scripts/lib.sh"

need_cmd adb hs python3 curl jq ss flock setsid
[ -x "$EMULATOR_BIN" ] || die "找不到模拟器：$EMULATOR_BIN（ANDROID_HOME=$ANDROID_HOME）"
[ -f "$HOME/.android/avd/$AVD_NAME.ini" ] || die "找不到 AVD $AVD_NAME（$HOME/.android/avd/$AVD_NAME.ini）；本技能只认 nmtest"

mkdir -p "$EVIDENCE_ROOT"
RUN_ID="$(date +%Y%m%dT%H%M%S)-$(git -C "$REPO_ROOT" rev-parse --short HEAD)"
RUN_DIR="$EVIDENCE_ROOT/$RUN_ID"
mkdir -p "$RUN_DIR"
exec > >(tee -a "$RUN_DIR/up.log") 2>&1

UP_OK=0
POINTER_WRITTEN=0
on_exit() {
  local code=$?
  trap - EXIT INT TERM
  if [ "$UP_OK" = 1 ]; then
    return
  fi
  log "up 未完成（exit=$code），回滚本次启动的资源"
  save_session || true
  teardown_session
  [ "$POINTER_WRITTEN" = 1 ] && rm -f "$CURRENT_RUN_FILE"
  exit "$code"
}
trap on_exit EXIT INT TERM

log "run-id $RUN_ID"
log "证据目录 $RUN_DIR"
acquire_lock
log "已持有会话锁 $LOCK_FILE（holder pid $LOCK_HOLDER_PID）"

if port_is_busy "$MOCK_PORT"; then
  pid="$(port_listener_pid "$MOCK_PORT")"
  die "端口 $MOCK_PORT 已被占用（pid=${pid:-未知}: $(pid_cmdline "${pid:-0}")）；先运行 down.sh 或手动处理，不要直接杀掉别人的进程"
fi

adb start-server >/dev/null 2>&1 || true
mapfile -t devices < <(adb devices | awk 'NR > 1 && NF >= 2 && $2 == "device" { print $1 }')
if [ "${#devices[@]}" -gt 1 ]; then
  die "检测到多个设备：${devices[*]}；本技能要求同一时刻只有一个模拟器，先关闭多余设备"
fi

if [ "${#devices[@]}" -eq 1 ]; then
  SERIAL="${devices[0]}"
  log "复用已在运行的设备 $SERIAL（down.sh 不会关闭它）"
  case "$SERIAL" in
    emulator-*) ;;
    *) die "检测到真机 $SERIAL；本技能默认只在 nmtest 模拟器上运行" ;;
  esac
  running_avd="$(adb -s "$SERIAL" emu avd name 2>/dev/null | head -n 1 | tr -d '\r' || true)"
  [ "$running_avd" = "$AVD_NAME" ] ||
    die "运行中的设备 $SERIAL 的 AVD 是 '${running_avd:-未知}'，本技能只认 $AVD_NAME"
  EMU_STARTED=0
else
  log "启动 AVD $AVD_NAME"
  setsid "$EMULATOR_BIN" -avd "$AVD_NAME" -no-window -no-audio -no-boot-anim \
    -no-snapshot -gpu swiftshader_indirect \
    > "$RUN_DIR/emulator.log" 2>&1 < /dev/null &
  EMU_PID=$!
  EMU_STARTED=1
  for i in $(seq 1 60); do
    SERIAL="$(adb devices | awk 'NR > 1 && $2 == "device" && $1 ~ /^emulator-/ { print $1; exit }')"
    [ -n "$SERIAL" ] && break
    sleep 1
  done
  [ -n "$SERIAL" ] || die "模拟器没有在 60s 内出现在 adb devices"
fi
save_session

adb -s "$SERIAL" wait-for-device
for i in $(seq 1 90); do
  booted="$(adb -s "$SERIAL" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r' || true)"
  [ "$booted" = "1" ] && break
  sleep 2
done
[ "${booted:-}" = "1" ] || die "模拟器没有完成启动（sys.boot_completed=$booted）"
log "设备就绪 $SERIAL"

log "构建隔离包"
(
  cd "$REPO_ROOT"
  ANDROID_HOME="$ANDROID_HOME" ./gradlew :app:assembleDebug -PappIdSuffix="$APP_SUFFIX" --console=plain
) 2>&1 | tee "$RUN_DIR/build.log"
APK="$REPO_ROOT/app/build/outputs/apk/debug/app-debug.apk"
[ -f "$APK" ] || die "构建没有产出 $APK"
app_id="$(jq -r '.applicationId' "$REPO_ROOT/app/build/outputs/apk/debug/output-metadata.json")"
[ "$app_id" = "$PKG" ] || die "APK applicationId=$app_id，期望 $PKG（-PappIdSuffix=$APP_SUFFIX）"

log "安装 $PKG"
adb -s "$SERIAL" install -r "$APK" 2>&1 | tee -a "$RUN_DIR/install.log"
INSTALLED=1
save_session

clear_out="$(adb -s "$SERIAL" shell pm clear "$PKG" 2>&1 | tr -d '\r')"
case "$clear_out" in
  *Success*) ;;
  *) die "pm clear 失败：$clear_out" ;;
esac
adb -s "$SERIAL" shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 ||
  log "WARN: 无法预授权通知权限（首次进入播放页会出现系统弹窗，需手动点 Allow）"
adb -s "$SERIAL" shell pm list packages | grep -q "^package:$PKG$" || die "安装后没有查到 $PKG"

AIRPLANE_PRIOR="$(adb -s "$SERIAL" shell cmd connectivity airplane-mode 2>/dev/null | tr -d '\r' || true)"
if [ "$AIRPLANE_PRIOR" != "enabled" ]; then
  adb -s "$SERIAL" shell cmd connectivity airplane-mode enable >/dev/null 2>&1 ||
    die "无法开启飞行模式；需要它阻断首次启动对生产端点的更新检查"
  AIRPLANE_SET=1
fi
save_session

if adb -s "$SERIAL" reverse --list 2>/dev/null | grep -q "tcp:$MOCK_PORT tcp:$MOCK_PORT"; then
  log "已存在 tcp:$MOCK_PORT 的 adb reverse，复用（down.sh 不会移除它）"
  REVERSE_ADDED=0
else
  adb -s "$SERIAL" reverse "tcp:$MOCK_PORT" "tcp:$MOCK_PORT"
  REVERSE_ADDED=1
fi

log "启动 mock"
setsid python3 "$REPO_ROOT/scripts/mock-server.py" --port "$MOCK_PORT" --tts-delay-ms 300 \
  > "$RUN_DIR/mock.log" 2>&1 < /dev/null &
MOCK_PID=$!
MOCK_STARTED=1
save_session
for i in $(seq 1 40); do
  curl -sf "http://127.0.0.1:$MOCK_PORT/healthz" >/dev/null 2>&1 && break
  sleep 0.25
done
curl -sf "http://127.0.0.1:$MOCK_PORT/healthz" > "$RUN_DIR/healthz-up.json" ||
  die "mock 没有在 $MOCK_PORT 就绪"
log "mock 就绪 $(cat "$RUN_DIR/healthz-up.json")"

printf '文件导入验证样本。第二句用于确认导入后进入预览。\n' |
  adb -s "$SERIAL" shell "cat > $SAMPLE_PATH" >/dev/null 2>&1 &&
  SAMPLE_PUSHED=1 || log "WARN: 无法推送文件导入样本 $SAMPLE_PATH"
save_session

log "冷启动（空数据目录）"
adb -s "$SERIAL" shell am start -n "$PKG/$MAIN_ACTIVITY" >/dev/null
wait_state_value '.library.isLoading' 'false' 90 || die "应用启动后 dump_state 一直不可用（见 $RUN_DIR/up.log）"
log "数据库已初始化"

broadcast_cmd clear_state > "$RUN_DIR/state-clear.json" || die "clear_state 失败"
wait_state_value '.library.itemCount' '0' 30 || die "clear_state 后资料库没有归零"
log "clear_state 完成"

broadcast_cmd configure \
  --es stepfun_endpoint "http://127.0.0.1:$MOCK_PORT/v1" \
  --es stepfun_key mock-stepfun-key \
  --es qwen_endpoint "http://127.0.0.1:$MOCK_PORT/v1" \
  --es qwen_key mock-qwen-key \
  --es llm_endpoint "http://127.0.0.1:$MOCK_PORT/v1" \
  --es llm_model mock-model \
  --es llm_key mock-llm-key \
  --es update_endpoint "http://127.0.0.1:$MOCK_PORT/repos/CNife/listen-reader/releases/latest" \
  --ei prefetch_count 6 --es theme dark > "$RUN_DIR/state-configure.json" ||
  die "configure 广播失败"
[ "$(jq -r '.ok' "$RUN_DIR/state-configure.json")" = "true" ] || die "configure 返回失败：$(cat "$RUN_DIR/state-configure.json")"

log "重启应用以加载 mock 端点"
adb -s "$SERIAL" shell am force-stop "$PKG"
sleep 1
adb -s "$SERIAL" shell am start -n "$PKG/$MAIN_ACTIVITY" >/dev/null
wait_state_value '.library.isLoading' 'false' 90 || die "重启后 dump_state 不可用"
wait_state_value '.stepFunEndpoint' "http://127.0.0.1:$MOCK_PORT/v1" 30 ||
  die "应用没有加载 mock StepFun 端点"

log "写入资料库种子"
broadcast_cmd seed_resource --es title "验证种子文章" --ez open false > "$RUN_DIR/state-seed.json" ||
  die "seed_resource 失败"
[ "$(jq -r '.ok' "$RUN_DIR/state-seed.json")" = "true" ] || die "seed_resource 返回失败"
wait_state_value '.library.itemCount' '1' 30 || die "种子资源没有进入资料库"
wait_state_value '.library.isLoading' 'false' 30 || die "seed 后资料库仍在加载"

if wait_state_value '.settings.update.releaseVersion' '0.3.0' 30; then
  log "自动更新检查命中 mock（v0.3.0）"
else
  log "WARN: 自动更新检查没有命中 mock；界面可能没有更新提示"
fi

ui_has() {
  "$HS" --device "$SERIAL" ui 2>/dev/null | grep -qF -- "$1"
}
log "连接 hs daemon 到 $SERIAL"
"$HS" use >/dev/null 2>&1 || log "WARN: hs use 失败，继续用 --device 尝试"
wait_for 30 ui_has "听我读" || die "资料库界面没有出现（hs ui 找不到 听我读）"
wait_for 30 ui_has "继续收听" || die "资料库没有出现「继续收听」卡片"
wait_for 30 ui_has "添加内容" || die "资料库没有出现「添加内容」按钮"

state_json > "$RUN_DIR/dump-state-ready.json" || die "最终 dump_state 失败"
curl -sf "http://127.0.0.1:$MOCK_PORT/healthz" > "$RUN_DIR/healthz-ready.json" || true
"$HS" --device "$SERIAL" see "$RUN_DIR/library-ready.png" >/dev/null 2>&1 || log "WARN: 截图失败"
printf '%s\n' "$RUN_DIR" > "$CURRENT_RUN_FILE"
POINTER_WRITTEN=1
save_session
"$SKILL_DIR/scripts/doctor.sh" > "$RUN_DIR/doctor.txt" 2>&1 || true
UP_OK=1

log "READY"
printf 'run-id: %s\n' "$RUN_ID"
printf 'evidence: %s\n' "$RUN_DIR"
printf 'device: %s   package: %s   mock: http://127.0.0.1:%s\n' "$SERIAL" "$PKG" "$MOCK_PORT"
printf 'next: eval "$(%s/scripts/session.sh)"\n' "$SKILL_DIR"
