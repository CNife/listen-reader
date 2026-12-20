# 采集预览

## Sub-features

- 页眉 `预览` + `返回`；预览对象为空时隐藏底部保存按钮并显示空态 `还没有预览内容，请先粘贴文本或导入文件。`。
- 来源行：`粘贴文本` / `文件` / 域名或常见站点名（`微信公众号` / `少数派` / `知乎` / `Medium` / `稀土掘金` / `GitHub`，空值兜底 `内容`），以及 meta `N 字 · N 句 · 来源：…`（仅当 `segmentation == L2` 时追加 ` · LLM 清洗`）。
- 可编辑标题（第一个输入框）与正文（第二个输入框，多行）；任一编辑都会作废当前 L2 结果（未配置态保持 `NOT_CONFIGURED`，其余状态 `l2Status` 退回 `NOT_RUN`，`segmentation` 退回 `RULE` 并按规则重新分段）。
- L2 状态区：五种状态——`RUNNING`（`正在用 LLM 清洗并分段…`）、`SUCCEEDED`（`LLM 分段` + `已清洗，N 段。`）、`FAILED`（`LLM 清洗失败` + 错误原因 + `重新清洗`）、`NOT_CONFIGURED`（`AI 清洗` + `未配置` + `还没有配置 LLM。分段会按规则进行。` + `去配置` + `重新清洗`）、`NOT_RUN`（`当前按规则分段。` + `重新清洗`）。
- 降级提示：`needsExpand` 为真且未切换全文时显示 `正文可能不完整` + `使用页面全文`；切换后显示 `已使用页面全文`（无操作按钮）。
- 错误状态卡：`出错` + 具体信息（如正文为空保存时提示 `正文为空，无法保存`）。
- 底部主按钮：`SUCCEEDED` 与 `NOT_RUN` 显示 `保存`，`RUNNING` / `FAILED` / `NOT_CONFIGURED` 显示 `保存（按规则分段）`，保存中显示 `保存中…`。
- 保存成功后自动打开播放页（初始 `isPlaying=false`，不自动出声）。

## How to get to it (user POV)

从采集页点 `提取正文`（网页）或 `预览`（文本），从文件选择器选完文件，或经系统分享传入文本/文件后自动进入。用户在预览里改标题/正文、按需点 `重新清洗`，点 `保存` 生成资源并进入播放页（不自动播音）；点 `返回` 执行出栈回到上一页（从采集进入回采集页且不清空 `capture`，经系统分享直达则回资料库）。

## Driving it with hs

用文本采集生成一个确定的预览：

```bash
eval "$(.agents/skills/verify-listen-reader/scripts/session.sh)"
V=.agents/skills/verify-listen-reader
hs tap "添加内容" --retries 5 --retry-delay 500
sleep 2
hs tap "粘贴文本"
sleep 2
hs fill 'class=EditText' 'Title edit verification. Second sentence verifies save.'
hs tap "预览"
sleep 4
hs ui | grep -E "预览|保存|已清洗|来源：粘贴文本"
$V/scripts/state.sh | jq '.capture | {mode,l2Status,previewSegmentCount,savedResourceId}'
# TEXT, SUCCEEDED, 3, null
```

编辑标题（会令 L2 作废转为 `NOT_RUN`）、点击 `重新清洗` 恢复 L2，再保存（第一个 `EditText` 是标题）：

```bash
hs fill 'class=EditText' '验证标题已编辑'
sleep 2
$V/scripts/state.sh | jq '.capture | {l2Status,previewSegmentCount}'
# NOT_RUN, 2（编辑标题会作废 L2，退回规则分段，但按钮文案仍为「保存」）
hs ui | grep -E "验证标题已编辑|当前按规则分段。|重新清洗|保存"

hs tap "重新清洗"
sleep 4
$V/scripts/state.sh | jq '.capture | {l2Status,previewSegmentCount}'
# SUCCEEDED, 4（前置标题段 + 3 段 mock 输出）
hs ui | grep -E "已清洗，4 段。|LLM 清洗"

hs tap "保存"
sleep 4
$V/scripts/state.sh | jq '{saved:.capture.savedResourceId, title:.player.title, segs:.player.segmentCount, isPlaying:.player.isPlaying, items:.library.itemCount}'
# 非空 id, "验证标题已编辑", 4, false, 2（本次 up 种子为 1，保存后 +1）
hs ui | grep -E "正在朗读|验证标题已编辑"
```

保存后返回（从播放页回资料库）：

```bash
hs tap "返回" --retries 5 --retry-delay 500
sleep 3
hs ui | grep "听我读"
```

按需覆盖 L2 `NOT_CONFIGURED` 与 `FAILED` 分支（测完恢复 mock LLM 配置）：

```bash
# 未配置分支：必须清空 llm_key（经引号传给远程 shell 的空串 ''），清空 llm_endpoint 只会回退默认端点
$ADB shell "am broadcast -a com.cnife.listenreader.DEBUG_CONTROL -p $PKG --es cmd configure --es llm_key ''"
sleep 2
$V/scripts/state.sh | jq '.settings.llmKeyConfigured'     # false
# 进入文本预览后断言：
# $V/scripts/state.sh | jq '.capture.l2Status'            # NOT_CONFIGURED
# hs ui | grep -E "未配置|去配置|重新清洗|保存（按规则分段）"

# 失败分支：填回 llm_key 并把 llm_endpoint 指向 mock 404 路径，然后点「重新清洗」
$ADB shell am broadcast -a com.cnife.listenreader.DEBUG_CONTROL -p "$PKG" \
  --es cmd configure --es llm_key mock-llm-key --es llm_endpoint "http://127.0.0.1:$MOCK_PORT/bad"
sleep 2
hs tap "重新清洗"
sleep 4
$V/scripts/state.sh | jq '.capture.l2Status'              # FAILED
hs ui | grep -E "LLM 清洗失败|重新清洗|保存（按规则分段）"

# 恢复 mock LLM 配置
$ADB shell am broadcast -a com.cnife.listenreader.DEBUG_CONTROL -p "$PKG" \
  --es cmd configure --es llm_key mock-llm-key --es llm_endpoint "http://127.0.0.1:$MOCK_PORT/v1"
```

## Gotchas

- 页面有两个 `EditText`：标题在前、正文在后。`hs fill 'class=EditText' …` 命中第一个；要改正文必须用更精确的选择器（例如带 `text~=` 的 daemon 语法）或先点正文框。
- 按钮文案为 `保存` 不代表一定是 L2 结果：编辑标题或正文后，`l2Status` 会从 `SUCCEEDED` 退回 `NOT_RUN`、`segmentation` 退回 `RULE`，按钮依然显示 `保存`；若需按 L2 保存，编辑后必须点 `重新清洗` 并等 `dump_state.capture.l2Status=SUCCEEDED`（或界面 `已清洗，N 段。`）。`RUNNING` / `FAILED` / `NOT_CONFIGURED` 时按钮才显示 `保存（按规则分段）`。
- mock LLM 的 `title` 字段不会成为默认标题：单行或首行超 80 字/带句末标点的粘贴文本默认标题为 `粘贴文本`，多行且首行符合标题规则时取首行，文件导入优先取 Markdown 一级标题、首行标题或去扩展名文件名。分段数由 mock 的切分规则决定，换输入文本就要重新确认 `previewSegmentCount`。
- 保存后导航到播放页（不自动播音），但界面切换比状态慢；`dump_state.player.resourceId` 已经变化时 `hs ui` 可能还在预览页，重新 `hs ui` 或等待再断言。
- 网页/文件的预览来源标签不同：常见域名映射名或 host（如 `127.0.0.1`）、`文件`、`粘贴文本`；meta 里的 `· LLM 清洗` 仅在 L2 分段时出现。
- 触发 `NOT_CONFIGURED` 要清空 `llm_key`（且在 `adb shell "..."` 内用 `''` 传空串，否则 `am broadcast` 报 `Argument expected after "llm_key"`）；清空 `llm_endpoint` 会回退到默认端点 `https://openrouter.ai/api/v1` 并在飞行模式下触发 `FAILED`。`使用页面全文` 分支需配合 `needsExpand=true` 的网页 fixture。
