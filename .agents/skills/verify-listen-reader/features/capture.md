# 采集

## Sub-features

- 顶部 `添加内容` 标题与 `返回`。
- 模式标签：`网页` / `粘贴文本`（Compose 选中态在 `hs ui` 里显示为 `selected=true` 的节点）。
- 网页模式：`网页链接` 标签、URL 输入框（占位 `https://…`）、`打开` 按钮（空提交内联提示 `请输入网址`）、内嵌 WebView（不可用时兜底 `网页视图不可用`）、工具栏 `网页后退` / `刷新` / 当前 host、主按钮 `提取正文`（无 URL 或提取中禁用，提取中显示 `正在提取…`）。
- 网页空态：`输入网址，页面会在这里打开。`、副标题 `提取后进入预览，可以修改标题和正文。`、三步提示 `打开网页，生成离线快照` / `提取正文，切分为朗读文稿` / `预览编辑后保存，开始朗读`。
- 网页状态与错误态：页面加载中 `正在加载网页… N%`；正文提取中状态行默认显示 `正在提取正文…`，L3 自动展开时显示 `正在展开全文…（第 N 轮）`；需要人工操作时 `需要操作` + 说明；页面加载失败 `无法打开` + `重试`（重新加载）；提取失败或非 `http`/`https` 网址（`仅支持 http/https 网址`）显示 `提取失败` + `重试`（重新提取）；正文可能不完整时显示 `正文可能不完整` + `使用页面全文`（切换后显示 `已使用页面全文`）。
- 文本模式：`正文` 标题、`从文件导入`、多行粘贴框（占位 `把文章或段落粘贴到这里`）、主按钮 `预览`；空提交提示 `请先粘贴要朗读的文本`。
- 文件导入走系统 DocumentsUI 文件选择器（MIME 过滤 `text/*`、`application/octet-stream`，支持 `.txt` 与 `.md`/`.markdown`，上限 100 MB）；读取成功跳过手动点 `预览` 直接跳转预览页（返回栈仍保留采集页），读取失败停留在采集页并在输入框下方显示错误文案。
- 系统分享入口（`ACTION_SEND`）：接收外部 `text/*` 与 `application/octet-stream` 分享；带 `content://` 文件流时直达文件预览，含 `http`/`https` 链接的文本自动进入网页采集并加载，纯文本直达文本预览。

## How to get to it (user POV)

资料库底部点 `添加内容`。默认落在 `网页` 标签；点 `粘贴文本` 切到文本模式。网页模式输入 URL 后点 `打开` 在应用内加载页面，再点 `提取正文`；文本模式粘贴内容或点 `从文件导入`，再点 `预览`。左上 `返回` 丢弃当前采集并回资料库。

## Driving it with hs

```bash
eval "$(.agents/skills/verify-listen-reader/scripts/session.sh)"
V=.agents/skills/verify-listen-reader
```

进入采集、验证空网址提示，并确认锚点（不要用 `hs tap "网页"` 在资料库里找入口，那里也有同名筛选标签）：

```bash
hs tap "添加内容" --retries 5 --retry-delay 500
sleep 3
hs ui >/dev/null
hs ui | grep -E "网页链接|粘贴文本"                 # 网页模式锚点
$V/scripts/state.sh | jq '.capture | {mode,url,l2Status,previewSegmentCount}'
# URL, "", null, null
hs tap "打开"
sleep 2
hs ui | grep "请输入网址"                           # 空网址内联提示
```

文本模式空提交拦截与正常文本采集（正文与预期分段数是固定的）：

```bash
hs tap "粘贴文本"
sleep 2
hs ui >/dev/null
hs ui | grep -E "从文件导入|把文章或段落粘贴到这里"   # 文本模式锚点
hs tap "预览"
sleep 2
hs ui | grep "请先粘贴要朗读的文本"                 # 内联错误提示，仍停留在采集页
$V/scripts/state.sh | jq '.capture | {l2Status,previewSegmentCount}'   # null, null（dump_state.capture 无 preview 字段）

hs fill 'class=EditText' 'Verification run drives real UI via hs. Second sentence triggers mock LLM segmentation.'
hs tap "预览"
sleep 4
$V/scripts/state.sh | jq '.capture | {mode,l2Status,previewSegmentCount}'   # TEXT, SUCCEEDED, 3
hs ui | grep -E "87 字 · 3 句|已清洗，3 段|保存"
```

从预览退回采集页（仍停在文本标签）并验证文件导入：

```bash
hs tap "返回" --retries 5 --retry-delay 500
sleep 3
hs ui >/dev/null
hs ui | grep "从文件导入"                           # 预览页返回仅出栈回采集页，不丢弃 capture
printf '文件导入验证样本。第二句用于确认导入后进入预览。\n' |
  $ADB shell "cat > /sdcard/Download/lr-verify-sample.txt"
hs tap "从文件导入"
sleep 3
hs ui >/dev/null
hs ui | grep -E "Recent files|No items|Show roots"  # DocumentsUI 打开，Recent 可能为空
hs tap "Show roots"
sleep 2
hs ui >/dev/null                                    # 等抽屉动画落稳后再点 Downloads
hs tap "Downloads"
sleep 3
hs ui >/dev/null
hs ui | grep "lr-verify-sample.txt"                 # 文件出现在 Downloads
hs tap "lr-verify-sample.txt"
sleep 4
$V/scripts/state.sh | jq '.capture | {mode,url,l2Status,previewSegmentCount}'   # TEXT, "", SUCCEEDED, 4
hs ui | grep -E "文件|lr-verify-sample|24 字 · 4 句"
```

退回采集页切回网页标签（自动重置 `mode=URL`），验证网页采集（mock 公众号 fixture）：

```bash
hs tap "返回" --retries 5 --retry-delay 500
sleep 3
hs ui >/dev/null
hs tap "网页"
sleep 2
hs ui >/dev/null
hs ui | grep "网页链接"
$V/scripts/state.sh | jq '.capture | {mode,previewSegmentCount}'   # URL, null

hs fill 'class=EditText' "$MOCK_URL/mp.weixin.qq.com/s/wechat-article.html"
hs tap "打开"
sleep 4
hs ui >/dev/null
hs ui | grep -E "网页后退|刷新|127.0.0.1"           # 页面加载后才出现的工具栏锚点（空态已有禁用的「提取正文」，不要拿它判加载完成）
$V/scripts/state.sh | jq '.capture | {mode,url,isExtracting}'   # mode=URL, url=…, false
hs tap "提取正文"
sleep 6
$V/scripts/state.sh | jq '.capture | {l2Status,previewSegmentCount}'   # SUCCEEDED, 12
hs ui | grep -E "把通勤时间变成阅读时间|315 字 · 12 句|LLM 清洗"
```

两级返回丢弃（预览 → 采集 → 资料库）：

```bash
hs tap "返回" --retries 5 --retry-delay 500
sleep 3
hs ui >/dev/null
hs ui | grep "网页链接"                             # 回到采集页
hs tap "返回" --retries 5 --retry-delay 500
sleep 3
$V/scripts/state.sh | jq '.capture.mode'            # IDLE（在采集页点返回才调用 discardCapture）
hs ui | grep "听我读"                               # 回到资料库
```

## Gotchas

- 默认标签是 `网页`。`粘贴文本` 在资料库里也出现在「继续收听」卡片的副标题（如 4 段种子为 `粘贴文本 · 25%`）和资源行副标题（`粘贴文本 · 刚刚`）里；只有在采集页锚点（`网页链接` / `从文件导入`）出现后才能点标签。
- 从 `网页` 切到 `粘贴文本` 只切换本地 `textMode`，`dump_state.capture.mode` 仍维持 `URL`，直到点击非空 `预览` 或完成 `从文件导入` 才变为 `TEXT`。粘贴文本进入预览后 `capture.url` 保存输入文本，文件导入的 `capture.url` 为 `""`。
- `dump_state.capture` 只导出 `mode`、`url`、`isExtracting`、`l2Status`、`previewSegmentCount`、`savedResourceId`、`error`，没有 `preview` 字段；断言未生成预览应检查 `l2Status == null` 且 `previewSegmentCount == null`。
- 预览页 `返回` 只执行 `popBackStack()` 回到采集页，不调用 `discardCapture()`；若前面已有旧预览，未重置就测空提交时 `l2Status`/`previewSegmentCount` 仍会保留旧值。在采集页再点一次 `返回` 才会丢弃并回资料库。
- `hs ui` 与真实界面有延迟；刚点完 `添加内容`、切标签或展开 DocumentsUI 抽屉时，先 `sleep` 并刷新 `hs ui` 再填/点。`hs fill 'class=EditText'` 是原子设置，中文可靠；`hs type` 走按键，非 ASCII 不建议。
- 文件选择器的 `Recent files` 对 `adb shell` 推入的文件显示 `No items`（MediaStore 未索引）；必须 `Show roots` → 等抽屉落稳 → `Downloads`。`*[text="Downloads"]` 这类精确选择器在 DocumentsUI 里不稳，直接 `hs tap "Downloads"`。
- 文件导入成功会跳过手动点 `预览` 直接跳到预览页（但返回栈仍保留采集页）；`capture.mode` 是 `TEXT`、`capture.url` 为空。
- WebView 走明文 HTTP；应用 manifest 允许 cleartext，页面通过 `adb reverse tcp:18080` 取 mock fixture。reverse 不在时会看到 `无法打开`；不要为此改 hosts 或证书。
- 提取结果的句数/字数由 fixture 与 mock LLM 共同决定；mock LLM 按换行/句号切分，可能把 `标题：（无标题）`、`正文：` 也当成分段（文本模式 3 段就包含这两类行）。fixture 改动后更新这里的断言。
- 提取正文期间按钮文案会变 `正在提取…`；`dump_state.capture.isExtracting` 是更稳的等待条件。
