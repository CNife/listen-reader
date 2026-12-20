# 设置

## Sub-features

- 页眉 `设置` + `返回`。
- `朗读` 分区（含两张卡片）：
  - TTS 配置卡：当前服务摘要（`StepFun` / `step-tts-mini`、`千问` / `qwen-audio-3.0-tts-flash`、`自建` / `self-qwen3-tts`，状态 `已配置` / `缺少 Key` / 自建为 `缺少地址`）、服务切换（`StepFun` / `千问` / `自建`；提示 `切换服务后，打开中的资源会用新服务重新合成音轨。`）、对应凭据表单（`StepFun API Key`、`千问 API Key`，自建为 `服务地址` + `服务 Key（可选）`）、`保存`、`测试连接`（有未保存输入时禁用；可保存且有未保存输入时提示 `先保存再测试`）、`清除 Key`（已配置 Key 时显示，点击弹出 `取消`/`清除` 确认框）、`音色` + 当前音色名（默认分别为 `温柔女声` / `龙安欢` / `Serena`）+ `切换`（弹出音色表，支持切换与 `试听`）。
  - `播放偏好` 卡（副标题 `对所有服务生效`）：`预取句数` 的 `关闭`/`2`/`4`/`6`/`8`，关闭态说明为 `预取已关闭。`，开启态为 `播放当前句时预先合成后面 N 句，最多并行 2 句；与所选服务无关。`
- `清洗` 分区：`LLM 清洗`、`已配置`/`未配置`、`端点`、`模型`、`API Key`、`保存`、`测试连接`（成功显示 `LLM 连接正常`）、`清除 Key`（带确认弹窗）。
- `外观`：`跟随系统` / `浅色` / `深色`（同时同步状态栏与导航栏图标亮暗）。
- `维护`：`当前音轨`/`旧音轨` 大小、`清理旧音轨`、`版本 v0.1.0`、`自动检查更新` `开启`/`关闭`、`检查更新`（`检查中…` / `已是最新版本 vX`）、`新版本 v0.3.0` + release notes +（若已在资料库忽略）`已在资料库忽略该版本的提醒。` + `去更新`。
- 错误态：`出错` + 具体信息；凭据测试状态：`正在测试连接…` / `测试失败` / TTS 成功 `连接成功，已合成试听音频（N 秒）` / LLM 成功 `LLM 连接正常`。

## How to get to it (user POV)

资料库右上角齿轮（content-desc `设置`）进入；播放页无音频提示里的 `设置`、播放页缺 Key 错误行里的 `去设置`、预览页的 `去配置` 也会跳到同一页面。左上 `返回` 回上一页。服务切换、预取、主题、自动检查更新即时写入；凭据输入框需点 `保存` 生效，`测试连接` 针对的是**已保存**配置（输入框有未保存改动时会禁用并显示 `先保存再测试`）。

## Driving it with hs

```bash
eval "$(.agents/skills/verify-listen-reader/scripts/session.sh)"
V=.agents/skills/verify-listen-reader
```

进入设置并核对注入配置：

```bash
hs tap "设置" --retries 5 --retry-delay 500
sleep 3
hs ui | grep -E "朗读|StepFun|已配置|预取句数"
$V/scripts/state.sh | jq '{stepFunEndpoint, settings: (.settings | {themeMode,ttsModel,voice,prefetchCount,stepFunKeyConfigured,llmKeyConfigured})}'
# DARK, step-tts-mini, wenrounvsheng, 6, true, true
```

测试连接（真的向 mock 合成一段试听；切换 `千问` 同样可测）：

```bash
before=$(curl -s "http://127.0.0.1:$MOCK_PORT/healthz" | jq .tts_requests)
hs tap "测试连接"
sleep 4
hs ui >/dev/null
hs ui | grep "连接成功，已合成试听音频"
curl -s "http://127.0.0.1:$MOCK_PORT/healthz" | jq --argjson b "$before" '{delta:(.tts_requests-$b)}'
# delta=1；mock.log 里有一条 START/END，文本是 你好，这是听我读的音色试听。

# 切换千问并测试连接（若有打开中的资源，切服务会立刻触发一次该资源当前段合成，故在切完后再采样 before）
hs tap "千问"
sleep 2
$V/scripts/state.sh | jq '.settings | {ttsModel, voice}'   # qwen-audio-3.0-tts-flash, longanhuan_v3.6
before_q=$(curl -s "http://127.0.0.1:$MOCK_PORT/healthz" | jq .tts_requests)
hs tap "测试连接"
sleep 4
hs ui >/dev/null
hs ui | grep "连接成功，已合成试听音频"
curl -s "http://127.0.0.1:$MOCK_PORT/healthz" | jq --argjson b "$before_q" '{delta:(.tts_requests-$b)}'
# delta=1（mock.log 出现 START_QWEN/END_QWEN）
hs tap "StepFun"
sleep 2
$V/scripts/state.sh | jq '.settings | {ttsModel, voice}'   # step-tts-mini, wenrounvsheng
```

预取档位（数字标签不能用文字 tap，会当成坐标；测试连接后下方会多出状态行导致纵向坐标下移，因此从当次 `hs ui` 动态取坐标，并用 `dump_state` 断言）：

```bash
hs tap "关闭"
sleep 2
$V/scripts/state.sh | jq '.settings.prefetchCount'         # 0（界面视觉显示「预取已关闭。」，但 hs ui 无障碍缓存可能仍保留旧文案）
coords6=$(hs ui | awk '/"6"/{print $NF}' | head -n 1 | tr ',' ' ')
hs tap $coords6
sleep 2
$V/scripts/state.sh | jq '.settings.prefetchCount'         # 6
```

滚动到清洗与外观区：测试 LLM 连接并切换主题（`hs swipe up` 不滚动这个 Column，用显式坐标）：

```bash
hs swipe 540 2000 540 600 300
sleep 2
hs ui >/dev/null
hs ui | grep -E "外观|浅色|深色|测试连接"
before_llm=$(curl -s "http://127.0.0.1:$MOCK_PORT/healthz" | jq .llm_requests)
coords_llm_test=$(hs ui | awk '/"测试连接"/{print $NF}' | tail -n 1 | tr ',' ' ')
hs tap $coords_llm_test
sleep 4
hs ui >/dev/null
hs ui | grep "LLM 连接正常"
curl -s "http://127.0.0.1:$MOCK_PORT/healthz" | jq --argjson b "$before_llm" '{delta:(.llm_requests-$b)}'
# delta=1

hs tap "浅色"
sleep 2
$V/scripts/state.sh | jq '.settings.themeMode'             # LIGHT
hs tap "深色"
sleep 2
$V/scripts/state.sh | jq '.settings.themeMode'             # DARK
```

维护区：切换自动检查更新与手动检查更新：

```bash
hs ui | grep -E "当前音轨|旧音轨|清理旧音轨|版本|v0.1.0|自动检查更新|检查更新"
hs tap "关闭"
sleep 2
$V/scripts/state.sh | jq '.settings.update.autoCheck'      # false
hs tap "开启"
sleep 2
$V/scripts/state.sh | jq '.settings.update.autoCheck'      # true
before=$(curl -s "http://127.0.0.1:$MOCK_PORT/healthz" | jq .release_requests)
hs tap "检查更新"
sleep 4
curl -s "http://127.0.0.1:$MOCK_PORT/healthz" | jq --argjson b "$before" '{delta:(.release_requests-$b)}'
# delta=1
tail -n 1 "$RUN_DIR/mock.log"                              # RELEASE 0.3.0 apk=…
hs ui | grep -E "新版本 v0.3.0|mock release notes"
```

存储清理只列不自动执行（会动音频缓存，按需再跑）：

```bash
hs ui | grep -E "当前音轨|旧音轨|清理旧音轨"
```

## Gotchas

- 这一页是 `Column + verticalScroll`，`hs swipe up` 在这里没有滚动效果；用 `hs swipe 540 2000 540 600 300` 或当次 `hs ui` 的节点坐标。
- `预取句数` 的标签是纯数字，`hs tap "4"` 会被解析成坐标并报 `tap with a single number is ambiguous`；且上方 `测试连接` 出现结果文案会把 `播放偏好` 卡片向下推约 46–67 px，不要写死 `1705` 等纵坐标，统一从当次 `hs ui` 取坐标。此外 `hs ui` 对该卡片底部说明文案（`预取已关闭。` / `播放当前句时预先合成后面 N 句…`）可能保留无障碍树旧缓存，状态断言以 `dump_state.settings.prefetchCount` 与截图为准。
- 页面在 StepFun/千问模式下共有 4 个 `EditText`（朗读 Key 1 个 + LLM 端点/模型/Key 3 个），自建模式下有 5 个（首框是明文 `服务地址`，次框是 `服务 Key（可选）`）；且 `保存`、`测试连接`、`清除 Key` 在朗读区和清洗区各有一套，点清洗区按钮前先滚动并确认 `hs ui` 坐标。真实 Key 永远不要出现在证据里，本技能只用 `mock-*`。
- 设置写入是即时的 DataStore 持久化；`pm clear` 才能回到出厂。`clear_state` 会保留 StepFun/千问/LLM Key、主题与预取，但会清除自建服务配置（`selfEndpoint`/`selfKey`）并重置 `DEBUG_PREFS` 里的 mock 端点覆盖。另外 `dump_state` 不导出 `selfEndpoint` 和 `selfKeyConfigured`，验证自建服务需结合 `hs ui`。
- 主题切换会同时改变状态栏与导航栏图标亮暗及整页配色；切换后再截图，避免深浅色混淆。
- `检查更新` 和自动检查共用 mock 的 `/repos/CNife/listen-reader/releases/latest`；`release_requests` 是「真的出站过」的证据，且手动 `检查更新` 会清除 `ignored` 标记。界面上的 `新版本 v0.3.0` 也可能来自启动时的自动检查，先记 `release_requests` 再点。
- 三家 TTS 的 `testConnection` 均使用同一硬编码试听文案 `你好，这是听我读的音色试听。`；mock 的 `2.0 秒` 时长来自 `audio-fixture.mp3`，真实供应商的合成时长与音色表现会不同。
