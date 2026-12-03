# 采集

## Sub-features

- 顶部 `添加内容` 标题与 `返回`。
- 模式标签：`网页` / `粘贴文本`（Compose 选中态在 `hs ui` 里显示为 `selected=true` 的节点）。
- 网页模式：`网页链接` 标签、URL 输入框（占位 `https://…`）、`打开` 按钮、内嵌 WebView、工具栏 `网页后退` / `刷新`、主按钮 `提取正文`（提取中显示 `正在提取…`）。
- 网页空态：`输入网址，页面会在这里打开。`、三步提示 `打开网页，生成离线快照` / `提取正文，切分为朗读文稿` / `预览编辑后保存，开始朗读`。
- 网页错误态：`无法打开` + `重试`；需要人工操作时 `需要操作` + 说明；页面加载时 `正在加载网页… N%`。
- 文本模式：`正文` 标题、`从文件导入`、多行粘贴框（占位 `把文章或段落粘贴到这里`）、主按钮 `预览`；空提交提示 `请先粘贴要朗读的文本`。
- 文件导入走系统 DocumentsUI 文件选择器；选中 `.txt` 后直接进入预览（不经过采集页停留）。
- 页面失败：`提取失败` + `重试`。

## How to get to it (user POV)

资料库底部点 `添加内容`。默认落在 `网页` 标签；点 `粘贴文本` 切到文本模式。网页模式输入 URL 后点 `打开` 在应用内加载页面，再点 `提取正文`；文本模式粘贴内容或点 `从文件导入`，再点 `预览`。左上 `返回` 丢弃当前采集并回资料库。

## Driving it with hs

```bash
eval "$(.agents/skills/verify-listen-reader/scripts/session.sh)"
V=.agents/skills/verify-listen-reader
```

进入采集并确认锚点（不要用 `hs tap "网页"` 在资料库里找入口，那里也有同名筛选标签）：

```bash
hs tap "添加内容" --retries 5 --retry-delay 500
sleep 2
hs ui | grep -E "网页链接|粘贴文本|提取正文"     # 网页模式锚点
$V/scripts/state.sh | jq '.capture.mode'          # URL
```

网页采集（mock 提供的公众号 fixture）：

```bash
hs fill 'class=EditText' 'http://127.0.0.1:18080/mp.weixin.qq.com/s/wechat-article.html'
hs tap "打开"
sleep 4
hs ui | grep -E "WebView|127.0.0.1|提取正文"      # 页面工具栏与 WebView 出现
$V/scripts/state.sh | jq '.capture | {mode,url,isExtracting}'   # mode=URL, url=…, false
hs tap "提取正文"
sleep 6
$V/scripts/state.sh | jq '.capture | {l2Status,previewSegmentCount}'   # SUCCEEDED, 12
hs ui | grep -E "把通勤时间变成阅读时间|315 字 · 12 句|LLM 清洗"
```

文本采集（正文与预期分段数是固定的）：

```bash
hs tap "粘贴文本"
sleep 2
hs ui | grep -E "从文件导入|把文章或段落粘贴到这里"   # 文本模式锚点
hs fill 'class=EditText' 'Verification run drives real UI via hs. Second sentence triggers mock LLM segmentation.'
hs tap "预览"
sleep 4
$V/scripts/state.sh | jq '.capture | {mode,l2Status,previewSegmentCount}'   # TEXT, SUCCEEDED, 3
hs ui | grep -E "87 字 · 3 句|已清洗，3 段|保存"
```

不输入直接提交：

```bash
# 在刚切到文本模式、输入框仍为空时执行
hs tap "预览"
sleep 1
hs ui | grep "请先粘贴要朗读的文本"                 # 内联错误提示，仍停留在采集页
$V/scripts/state.sh | jq '.capture.preview'         # null
```

文件导入：

```bash
printf '文件导入验证样本。第二句用于确认导入后进入预览。\n' |
  $ADB shell "cat > /sdcard/Download/lr-verify-sample.txt"
hs tap "从文件导入"
sleep 3
hs ui | grep -E "Recent files|No items|Show roots"  # DocumentsUI 打开，Recent 可能为空
hs tap "Show roots"
sleep 1
hs tap "Downloads"
sleep 2
hs ui | grep "lr-verify-sample.txt"                 # 文件出现在 Downloads
hs tap "lr-verify-sample.txt"
sleep 3
$V/scripts/state.sh | jq '.capture | {mode,previewSegmentCount}'   # TEXT, 4
hs ui | grep -E "文件|lr-verify-sample|24 字 · 4 句"
```

返回丢弃：

```bash
hs tap "返回"
sleep 2
$V/scripts/state.sh | jq '.capture.mode'            # IDLE
hs ui | grep "听我读"                               # 回到资料库（界面刷新可能再晚 1–2 秒）
```

## Gotchas

- 默认标签是 `网页`。`粘贴文本` 在资料库里也出现在「继续收听」卡片的副标题（`粘贴文本 · 100%`）里；只有在采集页锚点（`网页链接` / `从文件导入`）出现后才能点标签。
- `hs ui` 与真实界面有延迟；刚点完 `添加内容` 或切标签时，先 `hs ui` 重新读，再填/点。`hs fill 'class=EditText'` 是原子设置，中文可靠；`hs type` 走按键，非 ASCII 不建议。
- 文件选择器的 `Recent files` 对 `adb shell` 推入的文件显示 `No items`（MediaStore 未索引）；必须 `Show roots` → `Downloads`。`*[text="Downloads"]` 这类精确选择器在 DocumentsUI 里不稳，直接 `hs tap "Downloads"`。
- 文件导入不经过采集页：选中后服务直接生成 preview，界面跳到预览页；`capture.mode` 是 `TEXT`、`capture.url` 为空。
- WebView 走明文 HTTP；应用 manifest 允许 cleartext，页面通过 `adb reverse tcp:18080` 取 mock fixture。reverse 不在时会看到 `无法打开`；不要为此改 hosts 或证书。
- 提取结果的句数/字数由 fixture 与 mock LLM 共同决定；mock LLM 按换行/句号切分，可能把 `标题：（无标题）`、`正文：` 也当成分段（文本模式 3 段就包含这两类行）。fixture 改动后更新这里的断言。
- 提取正文期间按钮文案会变 `正在提取…`；`dump_state.capture.isExtracting` 是更稳的等待条件。
