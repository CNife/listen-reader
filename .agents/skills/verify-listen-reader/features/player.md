# 播放

## Sub-features

- 页眉 `正在朗读` + `返回`。
- 标题区：来源标签、资源标题、`N 段 · 约 N 分钟 · 已听 N%`。
- 语段列表：当前段高亮并带 `selected=true`；合成中的当前段有进度圈；失败段带 `重试`。
- 播放坞：`上一句`、中央主按钮（content-desc 在 `播放`/`暂停` 之间切换）、`下一句`、进度条、`0:00`/总时长。
- 胶囊：倍速（`1×` → `1.25×` → `1.5×` …）、音色（默认 `温柔女声`）、`跟随朗读`/`自由浏览`、`睡眠定时`。
- 音色弹层：`音色`、`当前模型：…`、每个音色的 `试听`、单选、`完成`。
- 睡眠定时菜单：`5 分钟`、`15 分钟`、`30 分钟`、`60 分钟`，已设置时多一个 `关闭`；按钮文案变成 `睡眠定时 m:ss`。
- 空态：`没有正在播放的内容`；无音频提示 `还没有音频` + `设置`；错误行 `出错` + `去设置`/`重试这句`；通知权限提示 `通知未开启，锁屏控制不可用` + `开启`。

## How to get to it (user POV)

资料库点资源行，或点 `继续收听` 卡片；卡片右下角的 `播放` 也直接进入并开始。路由是 `player/{resourceId}`。左上 `返回` 回资料库。打开资源不会自动出声，要点中央主按钮；打开时会恢复上次的语段位置。

## Driving it with hs

```bash
eval "$(.agents/skills/verify-listen-reader/scripts/session.sh)"
V=.agents/skills/verify-listen-reader
```

打开种子资源并确认已进入播放页：

```bash
hs tap "继续收听" --retries 5 --retry-delay 500
sleep 3
hs ui | grep -E "正在朗读|验证种子文章|4 段"
$V/scripts/state.sh | jq '.player | {title,segmentCount,currentIndex,isPlaying}'
# 验证种子文章, 4, 0, false
```

开始播放并核对 mock 合成为并行：

```bash
before=$(curl -s "http://127.0.0.1:$MOCK_PORT/healthz" | jq .tts_requests)
hs tap "播放"
sleep 2
$V/scripts/state.sh | jq '.player | {isPlaying,readyClipCount,generatingClipCount,failedClipCount}'
# true, 4, 0, 0（刚打开、还未播放过时 readyClipCount 从 0 涨到 4）
curl -s "http://127.0.0.1:$MOCK_PORT/healthz" |
  jq --argjson before "$before" '{delta:(.tts_requests-$before), max_active_tts}'
# delta=4, max_active_tts=2
tail -n 6 "$RUN_DIR/mock.log"        # START active=… max=… / END 交替
```

暂停（文案会在 `播放`/`暂停` 间切换，坐标更稳）：

```bash
hs tap 540 2105
sleep 1
$V/scripts/state.sh | jq '.player.isPlaying'    # false
```

切段（先暂停；切段本身会开始播放，读到索引后立刻断言，别等音频自动推进）：

```bash
hs tap "下一句"
sleep 1
$V/scripts/state.sh | jq '.player.currentIndex'  # 原索引 +1（末段保持）
hs tap "上一句"
sleep 1
$V/scripts/state.sh | jq '.player.currentIndex'  # 再减 1
```

倍速：

```bash
hs tap "1×"
sleep 2
hs ui | grep "1.25×"
```

音色弹层：

```bash
hs tap "温柔女声"
sleep 2
hs ui | grep -E "音色|当前模型|试听|完成"
hs tap "完成"
sleep 2
hs ui | grep "温柔女声"
```

跟随与睡眠定时：

```bash
hs tap "跟随朗读"
sleep 2
hs ui | grep -E "自由浏览|跟随朗读"       # 切换为 自由浏览
hs tap "睡眠定时"
sleep 1
hs tap "5 分钟"
sleep 2
hs ui | grep "睡眠定时 4:"                # 倒计时 m:ss
hs tap "睡眠定时"
sleep 1
hs tap "关闭"
sleep 2
hs ui | grep "睡眠定时"                   # 回到无倒计时文案
```

## Gotchas

- 首次进入播放页，如果通知权限没有预授权，会先弹 Android 系统对话框（`Allow 听我读 to send you notifications?`）；`up.sh` 已 `pm grant` 规避。手动跑时点 `Allow` 或 `Don’t allow` 后再继续。
- `dump_state` 的 `isPlaying` 与 `currentIndex` 会随播放自动推进；mock 音频只有约 2 秒，4 段会在几秒内播完。断言要在动作后 1–2 秒内取，或者先暂停。
- 切段（`上一句`/`下一句`/点语段行）在暂停时也会开始播放；`nextSegment` 在末段不越界，`previousSegment` 在首段不越界。
- 主按钮的 content-desc 依赖播放状态，刚点完时 `hs tap "暂停"` 可能还按旧树找不到；用固定坐标 `540 2105`（1080×2400）点同一个按钮。
- 睡眠定时与音色是弹层；弹层打开时播放坞的按钮不在可点树里，先 `完成`/选 `关闭` 或点弹层外坐标再操作。
- `跟随朗读` 打开时手动滑屏会切成 `自由浏览`；这是自动滚动与阅读位置的产品行为，不是失败。
- mock 音频是 `app/src/androidTest/assets/audio-fixture.mp3`，时长与真实 TTS 不同；真实音色、试听延迟、锁屏 MediaSession 只能在真机验证。
- 若界面显示 `还没有音频`，说明还没点播放或合成失败；先看 `dump_state.player.failedClipCount` 与 `mock.log` 的 `START/END`，再点 `重试`。
