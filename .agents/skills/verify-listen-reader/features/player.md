# 播放

## Sub-features

- 顶栏：`返回`、段数徽标 `N / M`、`设置` 图标；滚动时渐显资源标题与 `N / M 段`。界面没有 `正在朗读` 文案。
- 标题区：来源标签、资源标题、`N 段 · 约 N 分钟 · 已听 N%`（百分比按当前段序号计算，4 段首段为 25%，3 段首段为 33%，末段 100%）。
- 语段列表：每行可点击跳段；当前段高亮并带 `selected=true`，已读段文字置灰；合成中的当前段有进度圈；失败段行尾带 `重试`。非配置类失败会标记该段 `ERROR` 并自动跳过继续下一段，界面可短暂显示 `第 N 段朗读失败，已跳过`；配置类或末段失败停播并在上方显示 `出错` + 错误文案。
- 播放坞：`上一句`、中央主按钮（content-desc 在 `播放`/`暂停` 间切换，testTag `player-hero-play`）、`下一句`、时间 `0:00`/总时长、可点击/拖动的进度条（按位置映射到语段，气泡显示 `时间 · 第 N 段`）；当前段或下一段合成中时底部显示 `正在合成…`。
- 工具行四个入口：
  - 倍速：显示当前倍速（如 `1.0×`），点击弹出滑杆弹层（0.5–2.0 步进 0.1，下方标注 `0.5×`/`1.0×`/`1.5×`/`2.0×`，`恢复 1×`，`Close sheet`），即时持久化。
  - 音色：显示当前音色名 + 供应商短名（`本地` / `StepFun` / `千问`），点击弹出音色弹层。
  - 跟随：`跟随朗读` / `自由浏览`；自由浏览时右下出现 `回到第 N 段` 胶囊，自动滚动关闭、手动滑屏会切成自由浏览。
  - 睡眠定时：未设置显示 `未开启`，菜单含 `5 分钟`、`15 分钟`、`30 分钟`、`60 分钟`，已设置时多一个 `关闭`；按钮文案变成 `睡眠定时 m:ss`，到期自动暂停。
- 音色弹层：顶部三供应商 tab `本地 mili-tts` / `StepFun` / `千问`（当前模型高亮，未配 Key 的云供应商带 `尚未配置 Key` + `去设置`），下方列出当前模型的音色单选行与 `试听`（合成中行内显示 `合成中`，试听失败顶部显示 `试听失败`），底部 `完成`；点选音色行会原子切换当前模型+音色、切换或复用该资源的 `AudioTrack`、立即为当前段准备音频并自动关闭弹层。默认模型为 `mili-tts-zh-en-v0.3.0`、默认音色 `林溪`（mili 音色 `林溪`/`苏晴`/`陆川`，StepFun 27 个，千问 12 个）。
- 空态：`没有正在播放的内容`；无音频提示 `还没有音频` + `播放时会合成音频，并缓存在本机。` + `设置`（无任意 `READY` 段且非合成中时显示）；错误行 `出错` + 原因 + `去设置`（缺 Key）或 `重试这句`（其余可重试错误）；通知权限提示 `通知未开启，锁屏控制不可用` + `开启`。
- 默认 TTS 是本地 `mili-tts`（APK 内置 gguf/JNI，不经过 HTTP，也没有 mock 路由）；设置页可切到 StepFun / 千问，走 mock HTTP 并可观察 `healthz.tts_requests` 与 `mock.log`。

## How to get to it (user POV)

资料库点资源行、点 `继续收听` 卡片（整卡与右下角 `播放` 按钮行为相同，仅打开并导航，不自动播放），或在采集预览页点 `保存` 后自动跳转。路由是 `player/{resourceId}`。左上 `返回` 回上一页。打开资源不会自动出声，要点播放坞中央主按钮；打开时会恢复上次的语段与播放位置。

## Driving it with hs

先按 `README.md` 完成会话初始化（`eval "$(.agents/skills/verify-listen-reader/scripts/session.sh)"` 并设置 `V=.agents/skills/verify-listen-reader`）。

打开种子资源并确认已进入播放页：

```bash
hs tap "继续收听" --retries 5 --retry-delay 500
sleep 3
hs ui | grep -E "验证种子文章|4 段|1 / 4|还没有音频"
$V/scripts/state.sh | jq '.player | {title,segmentCount,currentIndex,isPlaying}'
# 验证种子文章, 4, 0, false
```

暂停与切段（在刚打开的初始暂停、第 0 段状态先做；显式暂停后切段保持 `isPlaying=false`）：

```bash
hs tap "播放"; sleep 1
$V/scripts/state.sh | jq '.player | {isPlaying,currentIndex}'    # true, 0
hs tap 540 2073                     # 主按钮中心（nmtest 1080×2400；以当次 hs ui/实测坐标为准）
sleep 1
$V/scripts/state.sh | jq '.player | {isPlaying,currentIndex}'    # false, 0
hs tap "上一句"; sleep 1
$V/scripts/state.sh | jq '.player | {currentIndex,isPlaying}'    # 保持在 0，false
hs tap "下一句"; sleep 1
$V/scripts/state.sh | jq '.player | {currentIndex,isPlaying}'    # 1, false
```

默认本地 mili 播放（不产生 mock TTS 请求；首次合成后剩余语段会快速播完）：

```bash
before=$(curl -s "http://127.0.0.1:$MOCK_PORT/healthz" | jq .tts_requests)
hs tap "播放"
sleep 12
$V/scripts/state.sh | jq '.player | {isPlaying,currentIndex,readyClipCount,generatingClipCount,failedClipCount,error}'
# 播完末尾时 isPlaying=false, currentIndex=3, readyClipCount=4, failedClipCount=0
curl -s "http://127.0.0.1:$MOCK_PORT/healthz" | jq --argjson before "$before" '{delta:(.tts_requests-$before)}'
# delta=0
$ADB logcat -d -s MiliTts:I | tail -n 5   # 本地合成日志（设置页测试本地合成时可见 mili synth elapsed_ms=…）
```

自然播完末段后的切段与播放行为（引擎已暂停并清除播放意图）：

```bash
hs tap "上一句"; sleep 1
$V/scripts/state.sh | jq '.player | {currentIndex,isPlaying}'    # 2, false
hs tap "下一句"; sleep 1
$V/scripts/state.sh | jq '.player | {currentIndex,isPlaying}'    # 3, false
hs tap "播放"; sleep 1
$V/scripts/state.sh | jq '.player | {currentIndex,isPlaying}'    # 3, true
```

倍速弹层与恢复：

```bash
hs tap "1.0×"; sleep 2
hs ui | grep -E "Close sheet|恢复 1×|SeekBar|0.5×|1.0×|1.5×|2.0×"
hs tap 692 2183                     # 点击滑杆约 1.5× 位置
sleep 1
hs ui | grep -E "1\.5×|恢复 1×"
hs tap "Close sheet" 2>/dev/null || hs tap 540 943
sleep 2
hs ui | grep -E "1\.5×|倍速"
hs tap "1.5×"; sleep 1
hs tap "恢复 1×"; sleep 1
hs tap 540 943 2>/dev/null || true
sleep 2
hs ui | grep -E "1\.0×"
```

音色弹层（试听、切到苏晴再切回林溪；切回旧音轨后 4 段缓存恢复）：

```bash
hs tap "林溪"; sleep 2
hs ui | grep -E "本地 mili-tts|StepFun|千问|林溪|苏晴|陆川|试听|完成"
hs tap "试听"; sleep 2
hs ui | grep -E "合成中|试听失败" || true
hs tap "苏晴"; sleep 3
$V/scripts/state.sh | jq '{settings:(.settings|{ttsModel,voice}),player:(.player|{readyClipCount,isPlaying,currentIndex})}'
# mili-tts-zh-en-v0.3.0, suqing, readyClipCount=1, isPlaying=false
hs ui | grep -E "苏晴|播放|正在合成"
hs tap "苏晴"; sleep 2
hs tap "林溪"; sleep 3
$V/scripts/state.sh | jq '{settings:(.settings|{ttsModel,voice}),player:(.player|{readyClipCount,isPlaying})}'
# mili-tts-zh-en-v0.3.0, linxi, readyClipCount=4
```

跟随与睡眠定时：

```bash
hs tap "跟随朗读"; sleep 2
hs ui | grep -E "自由浏览|回到第"
hs tap "回到第 3 段" 2>/dev/null || true    # 召回当前段
sleep 1
hs ui | grep -E "自由浏览|回到第"
hs tap "自由浏览"; sleep 2
hs ui | grep -F "跟随朗读"

hs tap "睡眠定时"; sleep 2
hs ui | grep -E "5 分钟|15 分钟|30 分钟|60 分钟"
hs tap "5 分钟"; sleep 2
hs ui | grep -E "睡眠定时 4:[0-5][0-9]"
hs tap "睡眠定时"; sleep 2
hs ui | grep -E "关闭"
hs tap "关闭"; sleep 2
hs ui | grep -F "未开启"
```

模拟失败续播与逐段重试（#69；先用设置页切到 StepFun 并把端点指向不可达，再在播放页播放）：

```bash
$ADB shell am broadcast -a com.cnife.listenreader.DEBUG_CONTROL -p "$PKG" \
  --es cmd configure --es stepfun_endpoint "http://127.0.0.1:1/v1"
# 在设置页把服务切到 StepFun、预取切到「关闭」，返回播放页并切到第 0 段
hs tap "播放"; sleep 20
$V/scripts/state.sh | jq '{player:(.player|{currentIndex,isPlaying,failedClipCount,error}),segments:[.segments[].status]}'
# 末段停播：currentIndex=3, isPlaying=false, failedClipCount>0（按已缓存段数量可能为 3–4），
# 飞行模式下 error="需要联网合成，请联网后重试"，segments 多为 ERROR/READY 混合
hs ui >/dev/null; hs ui | grep -E "出错|重试这句|重试" | head

$ADB shell am broadcast -a com.cnife.listenreader.DEBUG_CONTROL -p "$PKG" \
  --es cmd configure --es stepfun_endpoint "http://127.0.0.1:$MOCK_PORT/v1"
sleep 2
hs tap "重试这句"; sleep 4
$V/scripts/state.sh | jq '{player:(.player|{currentIndex,isPlaying,failedClipCount,error}),segments:[.segments[].status]}'
# 当前段修复为 READY，error=null，currentIndex 仍为 3
# 再点旧跳过段行尾的「重试」（坐标从 hs ui/截图取），currentIndex 保持 3，failedClipCount 递减
```

## Gotchas

- 首次进入播放页，如果通知权限没有预授权，会先弹 Android 系统对话框（`Allow 听我读 to send you notifications?`）；`up.sh` 已 `pm grant` 规避。手动跑时点 `Allow` 或 `Don’t allow` 后再继续。
- `dump_state.player` 导出 `resourceId`、`title`、`currentIndex`、`isPlaying`、`isPreparing`、`segmentCount`、`readyClipCount`、`generatingClipCount`、`failedClipCount`、`error`；不导出 `speed`、`follow`、`sleepTimer*`、`skippedSegment`，这些通过 `hs ui`/截图断言。`isPlaying` 与 `currentIndex` 会随播放自动推进，mock 音频只有约 2 秒，本地 mili 合成完 4 段也会在十几秒内播完；断言要在动作后尽快取或先暂停。
- 切段（`上一句`/`下一句`/点语段行）按 `wantPlaying` 决定是否续播：显式暂停后切段保持 `isPlaying=false`，播放态切段继续播放；`nextSegment` 在末段不越界，`previousSegment` 在首段不越界。自然播完末段会暂停引擎并清除播放意图，此时直接点 `上一句`/`下一句` 保持 `isPlaying=false`；直接点中央主按钮从末段开头重新进入播放。
- 主按钮的 content-desc 依赖播放状态且 `hs ui` 可能滞后，刚点完 `hs tap "暂停"` 可能按旧树找不到；用主按钮坐标（nmtest 当前为 `540 2073`，旧文档的 `540 2105` 已失效）或先 `hs ui` 确认后再操作。
- 倍速在 #60 后改为滑杆弹层（0.5–2.0 步进 0.1），不再循环点击切换；弹层打开时播放坞按钮不在可点树里，先 `Close sheet`/点弹层外关闭，再操作工具行。滑杆坐标取当次 `hs ui` 或截图。
- 音色弹层已在播放页内提供三供应商 tab，可直接切 StepFun/千问；模型切换不再只限设置页。点音色行立即切换并关闭弹层；云供应商缺 Key 时弹层显示 `尚未配置 Key` + `去设置`。声音试听在本地 mili 下不发 HTTP；StepFun/千问的试听与 `测试连接` 才计入 `healthz.tts_requests` 和 `mock.log`。
- 睡眠定时与音色是弹层；弹层打开时播放坞的按钮不在可点树里，先 `完成`/选 `关闭` 或点弹层外坐标再操作。
- `跟随朗读` 打开时手动滑屏会切成 `自由浏览`；这是自动滚动与阅读位置的产品行为，不是失败。`回到第 N 段` 胶囊用于召回当前段，切回跟随要点工具行的 `自由浏览`。
- 区分无音频提示与合成失败：尚未点播放且无已缓存语段时界面显示 `还没有音频` + `播放时会合成音频，并缓存在本机。` + `设置`（点中央 `播放` 开始合成，此时没有 `重试` 按钮）；合成失败（`failedClipCount > 0`，StepFun/千问结合 `mock.log` 的 `START/END`，本地 mili 结合 UI/日志）时失败语段行尾才出现 `重试`，末段或配置类失败上方出现 `出错` + `重试这句`/`去设置`。
- 本地 mili 首次加载/合成耗时在模拟器上可见波动，默认 `sleep 12` 是观察播完的近似值；要观察播放中的 `isPlaying=true`，在第 0 段点播放后立即取状态，或先用 StepFun mock（`/v1/audio/speech` 延迟 300ms、并行峰值受预取设置控制）。
- mock 音频是 `app/src/androidTest/assets/audio-fixture.mp3`（2.0 秒），本地 mili 生成 wav 时长由文本决定（种子约 0:11）；真实音色、试听延迟、锁屏 MediaSession 只能在真机验证。
