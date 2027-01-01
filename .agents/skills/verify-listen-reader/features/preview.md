# 采集预览

## Sub-features

- 页眉 `预览` + `返回`；预览对象为空时隐藏底部保存按钮并显示空态 `还没有预览内容，请先粘贴文本或导入文件。`。
- 来源行：`粘贴文本` / `文件` / 域名或常见站点名（`微信公众号` / `少数派` / `知乎` / `知乎专栏` / `雪球` / `Medium` / `稀土掘金` / `GitHub` / `36氪` / `Substack` / `X` / `哔哩哔哩` / `V2EX` / `简书` / `博客园` / `CSDN`，空值兜底 `内容`），以及 meta `N 字 · N 句 · 来源：…`（`N 字` 为正文长度，`N 句` 为当前分段草稿数；仅当 `segmentation == L2` 时追加 ` · LLM 清洗`）。
- 可编辑标题（第一个输入框）与正文（第二个输入框，多行）；任一编辑都会作废当前 L2 结果（未配置态保持 `NOT_CONFIGURED`，其余状态 `l2Status` 退回 `NOT_RUN`，`segmentation` 退回 `RULE` 并按规则重新分段）。编辑标题会把 `speakTitle` 置为 true，标题随即成为一个 `HEADING` 段；编辑正文时若 `TEXT && !speakTitle` 会重算标题为正文首句。
- 标题来源：单行粘贴文本默认标题取正文首个句末符前缀（`TextTitles.firstSentence`，最多 50 码点）并在已配置 LLM 时异步用 `generateTitle` 覆盖；多行首行不带句末标点且不超过 50 码点时取首行作标题；文件导入优先取 Markdown 一级标题、首行标题或去扩展名文件名。空标题保存时才回退到 `粘贴文本` / 来源标签。
- L2 状态区：五种状态——`RUNNING`（`正在用 LLM 清洗并分段…`）、`SUCCEEDED`（`LLM 分段` + `已清洗，N 段。`）、`FAILED`（`LLM 清洗失败` + 错误原因 + `重新清洗`）、`NOT_CONFIGURED`（`AI 清洗` + `未配置` + `还没有配置 LLM。分段会按规则进行。` + `去配置` + `重新清洗`）、`NOT_RUN`（`当前按规则分段。` + `重新清洗`）。
- L2 协议（#67 起）：`ScriptChunker` 按行切块（单块上限约 8000 字），LLM 必须返回恰好四字段 JSON `{"drop":[],"headings":[],"quotes":[],"clean":{}}`，且 `clean` 只允许删减；保留块由本地 `RuleSegmenter` 分句；失败或未配置时回退规则分段。
- 降级提示：`needsExpand` 为真且未切换全文时显示 `正文可能不完整` + `使用页面全文`；切换后显示 `已使用页面全文`（无操作按钮）。
- 错误状态卡：`出错` + 具体信息（如正文为空保存时提示 `正文为空，无法保存`）。
- 底部主按钮：`SUCCEEDED` 与 `NOT_RUN` 显示 `保存`，`RUNNING` / `FAILED` / `NOT_CONFIGURED` 显示 `保存（按规则分段）`，保存中显示 `保存中…`。
- 保存成功后自动打开播放页（初始 `isPlaying=false`，不自动出声）。

## How to get to it (user POV)

从采集页点 `提取正文`（网页）或 `预览`（文本），从文件选择器选完文件，或经系统分享传入文本/文件后自动进入。用户在预览里改标题/正文、按需点 `重新清洗`，点 `保存` 生成资源并进入播放页（不自动播音）；点 `返回` 执行出栈回到上一页（从采集进入回采集页且不清空 `capture`，经系统分享直达则回资料库）。

## Driving it with hs

先按 `README.md` 完成会话初始化（`eval "$(.agents/skills/verify-listen-reader/scripts/session.sh)"` 并设置 `V=.agents/skills/verify-listen-reader`）。

用文本采集生成一个确定的预览（mock LLM 返回四字段 JSON 与纯文本标题，L2 为 `SUCCEEDED`）：

```bash
hs tap "添加内容" --retries 5 --retry-delay 500
sleep 2
hs tap "粘贴文本"
sleep 2
hs tap "把文章或段落粘贴到这里"
hs fill 'class=EditText' '第一段足够长的句子内容。第二句用于验证规则分段。'
hs tap "预览"
sleep 5
hs ui >/dev/null; hs ui | grep -E "预览|保存|模拟生成标题：第一段足够长的句子内容。|24 字 · 2 句 · 来源：粘贴文本 · LLM 清洗|LLM 分段|已清洗，2 段。"
$V/scripts/state.sh | jq '.capture | {mode,l2Status,previewSegmentCount,savedResourceId}'
# TEXT, SUCCEEDED, 2, null
```

编辑标题（会令 L2 作废转为 `NOT_RUN`，并把标题加入朗读段）、点击 `重新清洗` 恢复 `SUCCEEDED` 分支，再保存（第一个 `EditText` 是标题）：

```bash
hs fill 'class=EditText' '验证标题已编辑'
sleep 2
$V/scripts/state.sh | jq '.capture | {l2Status,previewSegmentCount}'
# NOT_RUN, 3（标题 HEADING 段 + 2 个正文句段）
hs ui >/dev/null; hs ui | grep -E "验证标题已编辑|当前按规则分段。|重新清洗|保存"

hs tap "重新清洗"
sleep 4
$V/scripts/state.sh | jq '.capture | {l2Status,previewSegmentCount}'
# SUCCEEDED, 3
hs ui >/dev/null; hs ui | grep -E "LLM 分段|已清洗，3 段。|保存"

hs tap "保存"
sleep 4
$V/scripts/state.sh | jq '{saved:.capture.savedResourceId, title:.player.title, segs:.player.segmentCount, isPlaying:.player.isPlaying, items:.library.itemCount}'
# 非空 id, "验证标题已编辑", 3, false, 2（本次 up 种子为 1，保存后 +1）
hs ui >/dev/null; hs ui | grep -E "验证标题已编辑|3 段|已听 33%"
```

保存后返回（从播放页回资料库）：

```bash
hs tap "返回" --retries 5 --retry-delay 500
sleep 3
hs ui | grep "听我读"
```

有效 L2 分支（`SUCCEEDED`）由标准 mock 直接覆盖：同一文本样本（24 字、两句）得到 `l2Status=SUCCEEDED`、`previewSegmentCount=2`、meta `24 字 · 2 句 · 来源：粘贴文本 · LLM 清洗`，界面显示 `LLM 分段`、`已清洗，2 段。` 与 `保存`；标题由 `generateTitle` 的纯文本响应覆盖为 `模拟生成标题：第一段足够长的句子内容。`；保存后 `player.segmentCount=2`、`isPlaying=false`。

`NOT_CONFIGURED` 分支（`SUCCEEDED` 态没有 `重新清洗` 按钮，先编辑标题/正文退回 `NOT_RUN`；清空 `llm_key` 时必须把空串经引号交给远程 shell；测完恢复 mock LLM 配置）：

```bash
# 在预览页（若已回到资料库，按上一节创建预览）
$ADB shell "am broadcast -a com.cnife.listenreader.DEBUG_CONTROL -p $PKG --es cmd configure --es llm_key ''"
sleep 2
$V/scripts/state.sh | jq '.settings.llmKeyConfigured'     # false
hs fill 'class=EditText' '未配置标题'
sleep 2
$V/scripts/state.sh | jq '.capture | {l2Status,previewSegmentCount}'   # NOT_RUN, 2
hs tap "重新清洗" --retries 5 --retry-delay 500
sleep 4
$V/scripts/state.sh | jq '.capture.l2Status'              # NOT_CONFIGURED
hs ui >/dev/null; hs ui | grep -E "AI 清洗|未配置|还没有配置 LLM。分段会按规则进行。|去配置|重新清洗|保存（按规则分段）"

$ADB shell "am broadcast -a com.cnife.listenreader.DEBUG_CONTROL -p $PKG --es cmd configure --es llm_key mock-llm-key"
sleep 2
$V/scripts/state.sh | jq '.settings.llmKeyConfigured'     # true
```

`FAILED` 分支：把 `llm_endpoint` 指到 mock 不存在的路径（如 `$MOCK_URL/missing`，不要带 `/v1`，否则仍会命中 mock 的 `/v1/chat/completions` 路由），编辑标题后点 `重新清洗`，错误原因显示 `LLM 请求失败（HTTP 404），请检查端点与模型`，按钮为 `保存（按规则分段）`；测完恢复 `$MOCK_URL/v1`。

## Gotchas

- 页面有两个 `EditText`：标题在前、正文在后。`hs fill 'class=EditText' …` 命中第一个；要改正文必须用更精确的选择器（例如带 `text~=` 的 daemon 语法）或先点正文框。采集页粘贴框若 fill 报 `set_text-rejected`，先点占位文案聚焦再 fill。
- 按钮文案为 `保存` 不代表一定是 L2 结果：编辑标题或正文后，`l2Status` 会从 `SUCCEEDED` 退回 `NOT_RUN`、`segmentation` 退回 `RULE`，按钮依然显示 `保存`；若需按 L2 保存，编辑后必须点 `重新清洗` 并等 `dump_state.capture.l2Status=SUCCEEDED`（或界面 `已清洗，N 段。`）。`RUNNING` / `FAILED` / `NOT_CONFIGURED` 时按钮显示 `保存（按规则分段）`。
- 标题规则已改为 `TextTitles`：单行/首句前缀最多 50 码点，编辑标题会把 `speakTitle` 置为 true，所以同一正文在“初始预览”是 2 段，编辑标题并重新清洗后变为 3 段（标题 HEADING + 2 句）。mock 的 `generateTitle` 返回纯文本 `模拟生成标题：<正文前 12 码点>`，所以单行文本预览标题显示 `模拟生成标题：第一段足够长的句子内容。`；文件/网页/已有标题不会被 `generateTitle` 覆盖。分段数由 `RuleSegmenter` 规则决定，换输入文本就要重新确认 `previewSegmentCount`。
- 标准会话的 `SUCCEEDED` 分支已由 mock 覆盖；`SUCCEEDED` 态没有 `重新清洗` 按钮，要重跑 L2 需先编辑标题/正文退回 `NOT_RUN`。`hs ui | grep "LLM 清洗"` 会误命中 `LLM 清洗失败`，要精确断言 `已清洗` 或 `LLM 清洗失败`。
- 保存后导航到播放页（不自动播音），但界面切换比状态慢；`dump_state.player.resourceId` 已经变化时 `hs ui` 可能还在预览页，重新 `hs ui` 或等待再断言。
- 网页/文件的预览来源标签不同：常见域名映射名或 host（如 `127.0.0.1`）、`文件`、`粘贴文本`；meta 里的 `· LLM 清洗` 仅在 L2 分段时出现。
- 触发 `NOT_CONFIGURED` 要清空 `llm_key`（且在 `adb shell "..."` 内用 `''` 传空串，否则 `am broadcast` 报 `Argument expected after "llm_key"`），并把预览编辑回 `NOT_RUN` 后点 `重新清洗`；清空 `llm_endpoint` 会回退到默认端点 `https://openrouter.ai/api/v1` 并在飞行模式下触发 `FAILED`。`使用页面全文` 分支需配合 `needsExpand=true` 的网页 fixture。
