# 设置

## Sub-features

- 页眉 `设置` + `返回`。
- `朗读` 分区（两张卡片）：
  - TTS 配置卡：当前服务摘要（`StepFun` / `step-tts-mini`、`千问` / `qwen-audio-3.0-tts-flash`、`本地 mili-tts` / `mili-tts-zh-en-v0.3.0`，云状态 `已配置` / `缺少 Key`，本地状态 `本地离线 · 无需 Key`）、服务切换（`StepFun` / `千问` / `本地 mili-tts`；提示 `切换服务后，打开中的资源会用新服务重新合成音轨。`）。默认服务为 `本地 mili-tts`、默认音色 `林溪`。
  - 云供应商分支：对应凭据表单（`StepFun API Key` / `千问 API Key`，占位 `sk-…`，提示 `留空保存不会改动已存 Key。`）、`保存`、`测试连接`（有未保存输入时禁用并提示 `先保存再测试`）、`清除 Key`（已配置 Key 时显示，点击弹出 `取消`/`清除` 确认框）；缺 Key 时有警告条。
  - 本地 mili 分支：`内置本地模型，离线朗读无需任何 API Key。` 与 `测试本地合成` 按钮（不计数 mock HTTP）。
  - 共用行：`音色` + 当前音色名 + `切换`（弹出当前模型的音色表，设置页音色表不带供应商 tab，支持切换与 `试听`；mili 列表为 `林溪`/`苏晴`/`陆川`）。
  - 凭据测试状态：`正在测试连接…` / `测试失败`；TTS 成功在云供应商显示 `连接成功，已合成试听音频（N 秒）`，本地显示 `本地合成成功（N 秒）`。
  - `播放偏好` 卡（副标题 `对所有服务生效`）：`预取句数` 的 `关闭`/`2`/`4`/`6`/`8`，关闭态说明为 `预取已关闭。`，开启态为 `播放当前句时预先合成后面 N 句，最多并行 2 句；与所选服务无关。`
- `清洗` 分区：`LLM 清洗`、`已配置`/`未配置`、提示 `Key 已加密保存。留空 Key 输入框不会改动它。`、`端点`、`模型`、`API Key`、`保存`、`测试连接`（成功显示 `LLM 连接正常`）、`清除 Key`（带确认弹窗）。
- `外观`：`跟随系统` / `浅色` / `深色`（同时同步状态栏与导航栏图标亮暗）。
- `维护`：`当前音轨`/`旧音轨` 大小、`清理旧音轨`（说明 `只删除非活动音轨（切换音色前合成的旧音频），当前正在使用的音轨会保留。`）、`版本 v0.1.0`、`自动检查更新` `开启`/`关闭`、`检查更新`（`检查中…` / `已是最新版本 vX`）、`新版本 v0.3.0` + release notes +（若已在资料库忽略）`已在资料库忽略该版本的提醒。` + `去更新`。
- 错误态：`出错` + 具体信息。

## How to get to it (user POV)

资料库右上角齿轮（content-desc `设置`）进入；播放页顶栏的 `设置` 图标、播放页无音频/缺 Key 提示里的 `设置`/`去设置`、预览页的 `去配置` 也会跳到同一页面。左上 `返回` 回来源页。服务切换、预取、主题、自动检查更新即时写入；凭据输入框需点 `保存` 生效，`测试连接` 针对的是**已保存**配置（输入框有未保存改动时会禁用并显示 `先保存再测试`）。

## Driving it with hs

先按 `README.md` 完成会话初始化（`eval "$(.agents/skills/verify-listen-reader/scripts/session.sh)"` 并设置 `V=.agents/skills/verify-listen-reader`）。

进入设置并核对注入配置：

```bash
hs tap "设置" --retries 5 --retry-delay 500
sleep 3
hs ui | grep -E "朗读|本地 mili-tts|本地离线|预取句数"
$V/scripts/state.sh | jq '{stepFunEndpoint, settings: (.settings | {themeMode,ttsModel,voice,prefetchCount,stepFunKeyConfigured,qwenKeyConfigured,llmKeyConfigured})}'
# themeMode=DARK, ttsModel=mili-tts-zh-en-v0.3.0, voice=linxi, prefetchCount=6, 三个 Key 均已配置
```

本地 mili 测试合成（默认服务，无 HTTP；首次加载模型可能慢，用 wait/sleep 留足时间）：

```bash
before=$(curl -s "http://127.0.0.1:$MOCK_PORT/healthz" | jq .tts_requests)
hs tap "测试本地合成"
sleep 10
hs ui >/dev/null; hs ui | grep "本地合成成功"
curl -s "http://127.0.0.1:$MOCK_PORT/healthz" | jq --argjson b "$before" '{delta:(.tts_requests-$b)}'
# delta=0；logcat 里可见 MiliTts: mili synth elapsed_ms=… audio_ms=… voice=linxi
$ADB logcat -d -s MiliTts:I | tail -n 3
```

音色弹层切换（设置页只列当前模型音色，无供应商 tab）：

```bash
hs tap "切换"; sleep 2
hs ui | grep -E "音色|林溪|苏晴|陆川|试听|完成"
hs tap "苏晴"; sleep 2
$V/scripts/state.sh | jq '.settings | {ttsModel,voice}'       # mili-tts-zh-en-v0.3.0, suqing
hs tap "切换"; sleep 2
hs tap "林溪"; sleep 2
$V/scripts/state.sh | jq '.settings | {ttsModel,voice}'       # mili-tts-zh-en-v0.3.0, linxi
```

在无测试结果行干扰时验证预取档位（数字标签不能被 `hs tap "6"` 当文字点，用 `hs find` 取实时中心坐标）：

```bash
hs tap "关闭"; sleep 2
$V/scripts/state.sh | jq '.settings.prefetchCount'            # 0
coords6=$(hs find '*[text="6"]' | head -n 1 | sed -n 's/.*center=(\([0-9]*\),\([0-9]*\)).*/\1 \2/p')
hs tap $coords6; sleep 2
$V/scripts/state.sh | jq '.settings.prefetchCount'            # 6
```

云供应商连接测试（StepFun / 千问仍由 mock 覆盖；先切换再测，避免打开中资源切换触发额外合成影响计数）：

```bash
hs tap "StepFun"; sleep 3
$V/scripts/state.sh | jq '.settings | {ttsModel,voice}'       # step-tts-mini, wenrounvsheng
hs ui >/dev/null; hs ui | grep -E "StepFun API Key|保存|测试连接|清除 Key"
before=$(curl -s "http://127.0.0.1:$MOCK_PORT/healthz" | jq .tts_requests)
hs tap "测试连接"; sleep 4
hs ui >/dev/null; hs ui | grep "连接成功，已合成试听音频"
curl -s "http://127.0.0.1:$MOCK_PORT/healthz" | jq --argjson b "$before" '{delta:(.tts_requests-$b)}'
# delta=1；mock.log 有 START/END，文本是 你好，这是听我读的音色试听。

hs tap "千问"; sleep 3
$V/scripts/state.sh | jq '.settings | {ttsModel,voice}'       # qwen-audio-3.0-tts-flash, longanhuan_v3.6
before_q=$(curl -s "http://127.0.0.1:$MOCK_PORT/healthz" | jq .tts_requests)
hs tap "测试连接"; sleep 4
hs ui >/dev/null; hs ui | grep "连接成功，已合成试听音频"
curl -s "http://127.0.0.1:$MOCK_PORT/healthz" | jq --argjson b "$before_q" '{delta:(.tts_requests-$b)}'
# delta=1（mock.log 出现 START_QWEN/END_QWEN）

hs tap "本地 mili-tts"; sleep 3
$V/scripts/state.sh | jq '.settings | {ttsModel,voice}'       # mili-tts-zh-en-v0.3.0, linxi
```

滚动到清洗、外观与维护区（`hs swipe 540 1800 540 600 600`；`hs ui` 可能滞后，先 `sleep` 再刷新）：

```bash
hs swipe 540 1800 540 600 600; sleep 2
hs ui >/dev/null; hs ui | grep -E "LLM 清洗|端点|模型|测试连接|外观|浅色|深色|维护"

before_llm=$(curl -s "http://127.0.0.1:$MOCK_PORT/healthz" | jq .llm_requests)
hs tap "测试连接"; sleep 4
hs ui >/dev/null; hs ui | grep "LLM 连接正常"
curl -s "http://127.0.0.1:$MOCK_PORT/healthz" | jq --argjson b "$before_llm" '{delta:(.llm_requests-$b)}'
# delta=1

hs tap "浅色"; sleep 2
$V/scripts/state.sh | jq '.settings.themeMode'             # LIGHT
hs tap "深色"; sleep 2
$V/scripts/state.sh | jq '.settings.themeMode'             # DARK
```

维护区：切换自动检查更新与手动检查更新：

```bash
hs swipe 540 1800 540 700 500; sleep 2
hs ui >/dev/null; hs ui | grep -E "当前音轨|旧音轨|清理旧音轨|版本|v0.1.0|自动检查更新|检查更新|新版本|去更新"
hs tap "关闭"; sleep 2
$V/scripts/state.sh | jq '.settings.update.autoCheck'      # false
hs tap "开启"; sleep 2
$V/scripts/state.sh | jq '.settings.update.autoCheck'      # true
before=$(curl -s "http://127.0.0.1:$MOCK_PORT/healthz" | jq .release_requests)
hs tap "检查更新"; sleep 4
curl -s "http://127.0.0.1:$MOCK_PORT/healthz" | jq --argjson b "$before" '{delta:(.release_requests-$b)}'
# delta=1；mock.log 出现 RELEASE 0.3.0 apk=listen-reader-0.3.0.apk
$V/scripts/state.sh | jq '.settings.update'
# ignored 由 true 变 false（手动检查清除忽略标记），releaseVersion=0.3.0
tail -n 1 "$RUN_DIR/mock.log"
hs ui >/dev/null; hs ui | grep -E "新版本 v0.3.0|mock release notes"
```

存储清理只列不自动执行（会动音频缓存，按需再跑）：

```bash
hs ui | grep -E "当前音轨|旧音轨|清理旧音轨"
```

## Gotchas

- 这一页是 `Column + verticalScroll`，`hs swipe up` 在这里没有滚动效果；用 `hs swipe 540 1800 540 600 500` 或当次 `hs ui` 的节点坐标。
- `hs ui`/`hs find` 返回的节点坐标在测试结果行插入/消失或滚动后可能滞后（实测 `预取句数` 一行曾滞后约 200 px，`hs tap "文字"` 用实时树却能点中）；点数字档位或滑杆前先用 `hs find`/截图在当前状态下取中心坐标，必要时重新进入设置页刷新树。数字标签 `关闭`/`2`/`4`/`6`/`8` 里，`hs tap "6"` 会被解析成坐标并报 `ambiguous`，必须用坐标（`hs tap $coords` 或 `hs tap 712 1816` 这类实测值），且优先在任何连接测试结果行出现前测预取档位。
- 默认服务是本地 mili：顶部只有 `测试本地合成`，没有云凭据表单/保存/清除 Key；此时页面只有 3 个 `EditText`（LLM 端点/模型/Key）。切到 StepFun 或千问后变为 4 个；两套 `保存`、`测试连接`、`清除 Key` 同时存在，点清洗区按钮前先滚动并确认 `hs ui`/截图坐标。
- 若播放页有打开中的资源，切换服务会立刻触发当前段用新服务合成，可能让 `healthz.tts_requests` 跳变；先完成切换并等稳定，再采样 `before`/`before_q`。
- 真实 Key 永远不要出现在证据里，本技能只用 `mock-*`。本地 mili 不需要 Key；清空 `llm_key` 时记得在 `adb shell "..."` 里用引号传空串 `''`，否则 `am broadcast` 报参数缺失。
- 设置写入是即时的 DataStore 持久化；`pm clear` 才能回到出厂。`clear_state` 保留 StepFun/千问/LLM Key、主题、预取、`ttsModel` 与 `voice`，并重置 `DEBUG_PREFS` 里的 mock 端点覆盖。
- 主题切换会同时改变状态栏与导航栏图标亮暗及整页配色；切换后再截图，避免深浅色混淆。
- `检查更新` 和自动检查共用 mock 的 `/repos/CNife/listen-reader/releases/latest`；`release_requests` 是「真的出站过」的证据，且手动 `检查更新` 会清除 `ignored` 标记并让界面上的「已在资料库忽略该版本的提醒。」消失。界面上的 `新版本 v0.3.0` 也可能来自启动时的自动检查，先记 `release_requests` 再点。
- 两家云 TTS 的 `testConnection` 与本地 `测试本地合成` 均使用同一硬编码试听文案 `你好，这是听我读的音色试听。`；mock 的 `2.0 秒` 时长来自 `audio-fixture.mp3`，本地 mili 时长随合成文本变化（本次实测约 `3.3 秒`）；真实供应商与本地模型的合成时长和音色表现会不同。
- 默认 mili 免 Key 后，新装环境不再出现播放页 `去设置` 缺 Key 行；缺 Key 分支需手动清空对应云 Key 才能复现。
