# 播放

## Sub-features

- 页眉 `正在朗读` + `返回`。
- 标题区：来源标签、资源标题、`N 段 · 约 N 分钟 · 已听 N%`。
- 语段列表：每行可点击跳段；当前段高亮并带 `selected=true`，已读段文字置灰；合成中的当前段有进度圈；失败段带 `重试`。
- 播放坞：`上一句`、中央主按钮（content-desc 在 `播放`/`暂停` 之间切换）、`下一句`、只读进度条（不可拖动）、`0:00`/总时长；当前段或下一段合成中时底部显示 `正在合成…`。
- 胶囊：倍速（`0.5×` → `0.75×` → `1×` → `1.25×` → `1.5×` → `2×` 循环并持久化）、音色（默认 `温柔女声`，未映射回退 `音色`）、`跟随朗读`/`自由浏览`、`睡眠定时`。
- 音色弹层：`音色`、`当前模型：…`、每个音色的单选行与 `试听`（合成中显示 `合成中`，失败显示 `试听失败`）、底部 `完成`；点选其他音色行会切换或创建当前资源的 `AudioTrack`、立即为当前段准备音频并自动关闭弹层。供应商/模型切换在设置页，不在播放页。
- 睡眠定时菜单：`5 分钟`、`15 分钟`、`30 分钟`、`60 分钟`，已设置时多一个 `关闭`；按钮文案变成 `睡眠定时 m:ss`。
- 空态：`没有正在播放的内容`；无音频提示 `还没有音频` + `设置`（无任意 `READY` 段且非合成中时显示）；错误行 `出错` + `去设置`/`重试这句`；通知权限提示 `通知未开启，锁屏控制不可用` + `开启`。

## How to get to it (user POV)

资料库点资源行、点 `继续收听` 卡片（整卡与右下角 `播放` 按钮行为相同，仅打开并导航，不自动播放），或在采集预览页点 `保存` 后自动跳转。路由是 `player/{resourceId}`。左上 `返回` 回上一页。打开资源不会自动出声，要点播放坞中央主按钮；打开时会恢复上次的语段与播放位置。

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

切段（先暂停；暂停态切段保持 `isPlaying=false`，播放态切段才继续播放）：

```bash
idx=$($V/scripts/state.sh | jq '.player.currentIndex')
hs tap "下一句"
sleep 1
$V/scripts/state.sh | jq '.player | {currentIndex, isPlaying}'  # idx+1（末段保持）, false
hs tap "上一句"
sleep 1
$V/scripts/state.sh | jq '.player | {currentIndex, isPlaying}'  # 回到 idx, false
```

倍速：

```bash
hs tap "1×"
sleep 2
hs ui | grep -F "1.25×"
```

音色弹层（试听 + 切换音色 + 切回原音色）：

```bash
before_v=$(curl -s "http://127.0.0.1:$MOCK_PORT/healthz" | jq .tts_requests)
hs tap "温柔女声"
sleep 2
hs ui | grep -E "音色|当前模型：step-tts-mini|磁性男声|试听|完成"
hs tap "试听"
sleep 2
curl -s "http://127.0.0.1:$MOCK_PORT/healthz" | jq --argjson b "$before_v" '{audition_delta:(.tts_requests-$b)}'
# audition_delta >= 1
hs tap "磁性男声"
sleep 2
hs ui | grep -F "磁性男声"                                     # 点选后弹层自动关闭
$V/scripts/state.sh | jq '{voice:.settings.voice, ready:.player.readyClipCount, isPlaying:.player.isPlaying}'
# cixingnansheng, 1（新音轨即时合成当前段）, false
# 恢复温柔女声（原音轨 4 段缓存仍在）
hs tap "磁性男声"
sleep 2
hs tap "温柔女声"
sleep 2
$V/scripts/state.sh | jq '{voice:.settings.voice, ready:.player.readyClipCount}'   # wenrounvsheng, 4
```

跟随与睡眠定时：

```bash
hs tap "跟随朗读"
sleep 2
hs ui | grep -F "自由浏览"
hs tap "自由浏览"
sleep 2
hs ui | grep -F "跟随朗读"
hs tap "睡眠定时"
sleep 2
hs tap "5 分钟"
sleep 2
hs ui | grep -E "睡眠定时 4:[0-5][0-9]"                        # 倒计时 m:ss
hs tap "睡眠定时"
sleep 2
hs tap "关闭"
sleep 2
hs ui | grep -F "睡眠定时"                                     # 回到无倒计时文案
! hs ui | grep -qE "睡眠定时 [0-9]:"                           # 确认倒计时已清除
```

## Gotchas

- 首次进入播放页，如果通知权限没有预授权，会先弹 Android 系统对话框（`Allow 听我读 to send you notifications?`）；`up.sh` 已 `pm grant` 规避。手动跑时点 `Allow` 或 `Don’t allow` 后再继续。
- `dump_state` 的 `isPlaying` 与 `currentIndex` 会随播放自动推进；mock 音频只有约 2 秒，4 段会在几秒内播完。断言要在动作后 1–2 秒内取，或者先暂停。`dump_state.player` 不导出 `speed`、`follow`、`sleepTimer*`，这三项通过 `hs ui` 断言。
- 切段（`上一句`/`下一句`/点语段行）保持当前播放/暂停状态（`switchTo(..., autoPlay = wantPlaying)`）：暂停态切段保持 `isPlaying=false`，播放态切段继续播放；`nextSegment` 在末段不越界，`previousSegment` 在首段不越界。
- 主按钮的 content-desc 依赖播放状态，刚点完时 `hs tap "暂停"` 可能还按旧树找不到；用固定坐标 `540 2105`（1080×2400）点同一个按钮。
- 睡眠定时与音色是弹层；弹层打开时播放坞的按钮不在可点树里，先 `完成`/选 `关闭` 或点弹层外坐标再操作。
- `跟随朗读` 打开时手动滑屏会切成 `自由浏览`；这是自动滚动与阅读位置的产品行为，不是失败。
- mock 音频是 `app/src/androidTest/assets/audio-fixture.mp3`，时长与真实 TTS 不同；真实音色、试听延迟、锁屏 MediaSession 只能在真机验证。
- 区分无音频提示与合成失败：尚未点播放且无已缓存语段时界面显示 `还没有音频`（自带 `设置` 按钮，点中央 `播放` 开始合成，此时没有 `重试` 按钮）；只有合成失败（`dump_state.player.failedClipCount > 0`，结合 `mock.log` 的 `START/END`）时，失败语段行尾才出现 `重试` 且上方出现 `出错` + `重试这句`。
