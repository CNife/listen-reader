# 采集预览

## Sub-features

- 页眉 `预览` + `返回`。
- 来源行：`内容`/`粘贴文本`/`文件`/host，以及 meta `N 字 · N 句 · 来源：… · LLM 清洗`。
- 可编辑标题（第一个输入框）与正文（第二个输入框，多行）。
- L2 状态区：`正在用 LLM 清洗并分段…`、`LLM 分段` + `已清洗，N 段。`、`LLM 清洗失败` + `重新清洗`、未配置时 `AI 清洗` + `未配置` + `去配置`。
- 降级提示：`正文可能不完整` / `已使用页面全文` + `使用页面全文`。
- 底部主按钮 `保存`；L2 仍在跑时文案是 `保存（按规则分段）`，保存中 `保存中…`。
- 保存成功后自动打开播放页。

## How to get to it (user POV)

从采集页点 `提取正文`（网页）或 `预览`（文本），或从文件选择器选完文件后自动进入。用户在预览里改标题/正文，点 `保存` 生成资源并开始朗读；点 `返回` 回到采集页。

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

编辑标题并保存（第一个 `EditText` 是标题）：

```bash
hs fill 'class=EditText' '验证标题已编辑'
sleep 1
hs ui | grep "验证标题已编辑"
hs tap "保存"
sleep 4
$V/scripts/state.sh | jq '{title:.player.title, segs:.player.segmentCount, items:.library.itemCount}'
# "验证标题已编辑", 2, 2（本次 up 种子为 1，保存后 +1）
hs ui | grep "正在朗读"
```

保存后返回：

```bash
hs tap "返回"          # 从播放页回资料库；若在预览页，则回采集页
sleep 2
hs ui | grep -E "听我读|网页链接"
```

## Gotchas

- 页面有两个 `EditText`：标题在前、正文在后。`hs fill 'class=EditText' …` 命中第一个；要改正文必须用更精确的选择器（例如带 `text~=` 的 daemon 语法）或先点正文框。
- `保存` 只在 L2 完成后才等于「已清洗」结果；L2 运行中按钮是 `保存（按规则分段）`，此时保存会用规则分段。自动化先等 `dump_state.capture.l2Status=SUCCEEDED`（或界面 `已清洗，N 段。`）。
- mock LLM 的 `title` 字段不会成为默认标题；观测到的默认标题是来源标签（`粘贴文本`），编辑后才生效。分段数由 mock 的切分规则决定，换输入文本就要重新确认 `previewSegmentCount`。
- 保存后导航到播放页，但界面切换比状态慢；`dump_state.player.resourceId` 已经变化时 `hs ui` 可能还在预览页，重新 `hs ui` 或等待再断言。
- 网页/文件的预览来源标签不同：host（如 `127.0.0.1`）、`文件`、`粘贴文本`；meta 里的字数随 fixture 变。
- 本技能没有自动验证 L2 失败、未配置 LLM、`使用页面全文` 三个分支；要覆盖时用 `configure` 清空/改坏 `llm_endpoint` 或在 mock 上制造错误响应，再按同样的状态字段取证。
