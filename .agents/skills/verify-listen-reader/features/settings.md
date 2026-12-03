# 设置

## Sub-features

- 页眉 `设置` + `返回`。
- `朗读` 分区：当前服务摘要（`StepFun` / `step-tts-mini` / `已配置`）、服务切换（`StepFun` / `千问` / `自建`）、`StepFun API Key`（密码框，占位 `sk-…`）、`保存`、`测试连接`、`清除 Key`、`音色` + `温柔女声` + `切换`。
- `播放偏好`：`预取句数` 的 `关闭`/`2`/`4`/`6`/`8`，说明文案 `播放当前句时预先合成后面 N 句，最多并行 2 句；与所选服务无关。`
- `清洗` 分区：`LLM 清洗`、`已配置`/`未配置`、`端点`、`模型`、`API Key`、`保存`、`测试连接`、`清除 Key`。
- `外观`：`跟随系统` / `浅色` / `深色`。
- `维护`：`当前音轨`/`旧音轨` 大小、`清理旧音轨`、`版本 v0.1.0`、`自动检查更新` `开启`/`关闭`、`检查更新`、`新版本 v0.3.0` + release notes + `去更新`。
- 错误态：`出错` + 具体信息；凭据测试状态：`正在测试连接…` / `测试失败` / `连接成功，已合成试听音频（N 秒）`。

## How to get to it (user POV)

资料库右上角齿轮（content-desc `设置`）进入；播放页无音频提示里的 `设置`、预览页的 `去配置` 也会跳到同一页面。左上 `返回` 回上一页。所有改动即时写入，点 `保存`/`测试连接` 只是针对当前输入框。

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

测试连接（真的向 mock 合成一段试听）：

```bash
before=$(curl -s "http://127.0.0.1:$MOCK_PORT/healthz" | jq .tts_requests)
hs tap "测试连接"
sleep 4
hs ui | grep "连接成功，已合成试听音频"
curl -s "http://127.0.0.1:$MOCK_PORT/healthz" | jq --argjson b "$before" '{delta:(.tts_requests-$b)}'
# delta=1；mock.log 里有一条 START/END，文本是 你好，这是听我读的音色试听。
```

预取档位（数字标签不能用文字 tap，会当成坐标；用当次 `hs ui` 的坐标）：

```bash
# 先回到设置页顶部（未滚动），坐标来自 1080×2400 的 nmtest
hs tap 541 1705        # 4
sleep 2
$V/scripts/state.sh | jq '.settings.prefetchCount'     # 4
hs tap 712 1705        # 6
sleep 2
$V/scripts/state.sh | jq '.settings.prefetchCount'     # 6
hs ui | grep "预先合成后面"                            # 文案同步为 6
```

切换主题（`hs swipe up` 不滚动这个 Column，用显式坐标）：

```bash
hs swipe 540 2000 540 600 300
sleep 1
hs ui | grep -E "外观|浅色|深色"
hs tap "浅色"
sleep 2
$V/scripts/state.sh | jq '.settings.themeMode'         # LIGHT
hs tap "深色"
sleep 2
$V/scripts/state.sh | jq '.settings.themeMode'         # DARK
```

手动检查更新（维护区，滚动后可见）：

```bash
before=$(curl -s "http://127.0.0.1:$MOCK_PORT/healthz" | jq .release_requests)
hs tap "检查更新"
sleep 3
curl -s "http://127.0.0.1:$MOCK_PORT/healthz" | jq --argjson b "$before" '{delta:(.release_requests-$b)}'
# delta=1
tail -n 1 "$RUN_DIR/mock.log"                          # RELEASE 0.3.0 apk=…
hs ui | grep -E "新版本 v0.3.0|mock release notes"
```

存储清理只列不自动执行（会动音频缓存，按需再跑）：

```bash
hs ui | grep -E "当前音轨|旧音轨|清理旧音轨"
```

## Gotchas

- 这一页是 `Column + verticalScroll`，`hs swipe up` 在这里没有滚动效果；用 `hs swipe 540 2000 540 600 300` 或当次 `hs ui` 的节点坐标。
- `预取句数` 的标签是纯数字，`hs tap "4"` 会被解析成坐标并报 `tap with a single number is ambiguous`；必须用两个整数坐标或 `hs ui` 里的父节点坐标。
- 页面有两个密码输入框（StepFun 与 LLM）；`hs fill 'class=EditText'` 会命中第一个，别把 LLM Key 写进 StepFun 框。真实 Key 永远不要出现在证据里，本技能只用 `mock-*`。
- 设置写入是即时的 DataStore 持久化；`pm clear` 才能回到出厂，`clear_state` 不会清主题/预取/Key。所以每次 `up.sh` 都从空数据目录开始。
- 主题切换会同时改变状态栏图标与整页配色；切换后再截图，避免深浅色混淆。
- `检查更新` 和自动检查共用 mock 的 `/repos/CNife/listen-reader/releases/latest`；`release_requests` 是「真的出站过」的证据，界面上的 `新版本 v0.3.0` 也可能来自启动时的自动检查，先记 `release_requests` 再点。
- mock 的 `连接成功，已合成试听音频（2.0 秒）` 时长来自 `audio-fixture.mp3`；真实供应商的试听文本/时长会不同。
