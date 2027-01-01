# 采集

## Sub-features

- 顶部 `添加内容` 标题与 `返回`。
- 模式标签：`网页` / `粘贴文本`（Compose 选中态在 `hs ui` 里显示为 `selected=true` 的节点）。
- 网页模式：`网页链接` 标签、URL 输入框（占位 `https://…`）、`打开` 按钮（空提交内联提示 `请输入网址`）、内嵌 WebView（不可用时兜底 `网页视图不可用`）、工具栏 `网页后退` / `刷新` / 当前 host、主按钮 `提取正文`（无 URL 或提取中禁用，提取中显示 `正在提取…`）。
- 网页空态：`输入网址，页面会在这里打开。`、副标题 `提取后进入预览，可以修改标题和正文。`、三步提示 `打开网页，生成离线快照` / `提取正文，切分为朗读文稿` / `预览编辑后保存，开始朗读`。
- 网页状态与错误态：页面加载中 `正在加载网页… N%`；正文提取中状态行默认显示 `正在提取正文…`，L3 自动展开时显示 `正在展开全文…（第 N 轮）`；需要人工操作时 `需要操作` + 说明；页面加载失败 `无法打开` + `重试`（重新加载）；提取失败或非 `http`/`https` 网址（`仅支持 http/https 网址`）显示 `提取失败` + `重试`（重新提取）；正文可能不完整时显示 `正文可能不完整` + `使用页面全文`（切换后显示 `已使用页面全文`）。
- 网页提取模板 `app/src/main/assets/extract/templates.json`（v2）覆盖通用网页、微信公众号、雪球、知乎回答、知乎专栏等；微信公众号可经 `urlPattern` 在 mock 路径 `mp.weixin.qq.com/s/...` 下触发，雪球/知乎模板只按 `location.host` 匹配，`127.0.0.1` 下的 mock fixture 不会触发这些模板，只走通用/可读性提取。生产 host 白名单不放宽；真实 host 的模板提取与 loopback 不匹配由 `JsExtractorContractTest` 覆盖。
- 文本模式：`正文` 标题、`从文件导入`、多行粘贴框（占位 `把文章或段落粘贴到这里`）、主按钮 `预览`；空提交提示 `请先粘贴要朗读的文本`。
- 文件导入走系统 DocumentsUI 文件选择器（MIME 过滤 `text/*`、`application/octet-stream`，支持 `.txt` 与 `.md`/`.markdown`，上限 100 MB）；读取成功跳过手动点 `预览` 直接跳转预览页（返回栈仍保留采集页），读取失败停留在采集页并在输入框下方显示错误文案。
- 系统分享入口（`ACTION_SEND`）：接收外部 `text/*` 与 `application/octet-stream` 分享；带 `content://` 文件流时直达文件预览，含 `http`/`https` 链接的文本自动进入网页采集并加载，纯文本直达文本预览。
- 本地规则分段（#67 起作为 L2 失败回退与初始预览）：`RuleSegmenter` 只把 `。！？!?；;…` 当句末符，英文 `.` 不是句末符；单句超过 220 字再切长，短于 12 字会并入相邻句。标题是否进入朗读段由来源与操作决定。

## How to get to it (user POV)

资料库底部点 `添加内容`。默认落在 `网页` 标签；点 `粘贴文本` 切到文本模式。网页模式输入 URL 后点 `打开` 在应用内加载页面，再点 `提取正文`；文本模式粘贴内容或点 `从文件导入`，再点 `预览`。左上 `返回` 丢弃当前采集并回资料库。

## Driving it with hs

先按 `README.md` 完成会话初始化（`eval "$(.agents/skills/verify-listen-reader/scripts/session.sh)"` 并设置 `V=.agents/skills/verify-listen-reader`）。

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
hs ui >/dev/null; hs ui | grep "请输入网址"          # 空网址内联提示
```

文本模式空提交拦截与正常文本采集（mock LLM 返回四字段 JSON 与纯文本标题，L2 为 `SUCCEEDED`）：

```bash
hs tap "粘贴文本"
sleep 2
hs ui >/dev/null
hs ui | grep -E "从文件导入|把文章或段落粘贴到这里"   # 文本模式锚点
hs tap "预览"
sleep 2
hs ui | grep "请先粘贴要朗读的文本"                 # 内联错误提示，仍停留在采集页
$V/scripts/state.sh | jq '.capture | {l2Status,previewSegmentCount}'   # null, null（dump_state.capture 无 preview 字段）

hs tap "把文章或段落粘贴到这里"                     # 先聚焦输入框，避免 set_text-rejected
hs fill 'class=EditText' '第一段足够长的句子内容。第二句用于验证规则分段。'
hs tap "预览"
sleep 5
$V/scripts/state.sh | jq '.capture | {mode,l2Status,previewSegmentCount,savedResourceId}'
# TEXT, SUCCEEDED, 2, null
hs ui >/dev/null; hs ui | grep -E "模拟生成标题：第一段足够长的句子内容。|24 字 · 2 句 · 来源：粘贴文本 · LLM 清洗|LLM 分段|已清洗，2 段。|保存"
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
if hs ui | grep -q "lr-verify-sample.txt"; then    # DocumentsUI 可能直接停在 Downloads
  hs tap "lr-verify-sample.txt"
else
  hs tap "Show roots"; sleep 2; hs ui >/dev/null
  hs tap "Downloads"; sleep 3; hs ui >/dev/null
  hs ui | grep "lr-verify-sample.txt"
  hs tap "lr-verify-sample.txt"
fi
sleep 4
$V/scripts/state.sh | jq '.capture | {mode,url,l2Status,previewSegmentCount}'
# TEXT, "", SUCCEEDED, 1
hs ui >/dev/null; hs ui | grep -E "文件|lr-verify-sample|24 字 · 1 句 · 来源：文件 · LLM 清洗|LLM 分段|已清洗，1 段。|保存"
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
$V/scripts/state.sh | jq '.capture | {l2Status,previewSegmentCount}'   # SUCCEEDED, 10
hs ui >/dev/null; hs ui | grep -E "把通勤时间变成阅读时间|315 字 · 10 句 · 来源：127.0.0.1 · LLM 清洗|LLM 分段|已清洗，10 段。|保存"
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

系统分享纯文本（可选，直达文本预览）：

```bash
$ADB shell am start -a android.intent.action.SEND -t text/plain \
  --es android.intent.extra.TEXT '分享验证正文。第二句用于确认直达预览。' \
  -n "$PKG/com.cnife.listenreader.MainActivity"
sleep 4
$V/scripts/state.sh | jq '.capture | {mode,url,l2Status,previewSegmentCount}'
# TEXT, 分享验证正文。第二句用于确认直达预览。, SUCCEEDED, 1（两句短句被 RuleSegmenter 合并为 1 段）
```

## Gotchas

- 默认标签是 `网页`。`粘贴文本` 在资料库里也出现在「继续收听」卡片的副标题（如 4 段种子为 `粘贴文本 · 25%`）和资源行副标题（`粘贴文本 · 刚刚`）里；只有在采集页锚点（`网页链接` / `从文件导入`）出现后才能点标签。
- 从 `网页` 切到 `粘贴文本` 只切换本地 `textMode`，`dump_state.capture.mode` 仍维持 `URL`，直到点击非空 `预览` 或完成 `从文件导入` 才变为 `TEXT`。粘贴文本进入预览后 `capture.url` 保存输入文本，文件导入的 `capture.url` 为 `""`。
- `dump_state.capture` 只导出 `mode`、`url`、`isExtracting`、`l2Status`、`previewSegmentCount`、`savedResourceId`、`error`，没有 `preview` 字段；断言未生成预览应检查 `l2Status == null` 且 `previewSegmentCount == null`。
- 预览页 `返回` 只执行 `popBackStack()` 回到采集页，不调用 `discardCapture()`；若前面已有旧预览，未重置就测空提交时 `l2Status`/`previewSegmentCount` 仍会保留旧值。在采集页再点一次 `返回` 才会丢弃并回资料库。
- `hs ui` 与真实界面有延迟；刚点完 `添加内容`、切标签或展开 DocumentsUI 抽屉时，先 `sleep` 并刷新 `hs ui` 再填/点。`hs fill 'class=EditText'` 是原子设置，中文可靠；若返回 `set_text-rejected` 或焦点未建立，先 `hs tap` 占位文案/输入框再 fill。`hs type` 走按键，非 ASCII 不建议。
- 文件选择器可能直接停在 Downloads 并显示 `/sdcard/Download/lr-verify-sample.txt`；若停在 `Recent files` 且显示 `No items`（MediaStore 未索引），用 `Show roots` → 等抽屉落稳 → `Downloads`。`*[text="Downloads"]` 这类精确选择器在 DocumentsUI 里不稳，直接 `hs tap "Downloads"`。
- 文件导入成功会跳过手动点 `预览` 直接跳到预览页（但返回栈仍保留采集页）；`capture.mode` 是 `TEXT`、`capture.url` 为空。
- WebView 走明文 HTTP；应用 manifest 允许 cleartext，页面通过 `adb reverse tcp:18080` 取 mock fixture。reverse 不在时会看到 `无法打开`；不要为此改 hosts 或证书。
- `scripts/mock-server.py` 的 LLM 响应按请求类型分流：标题生成返回单行纯文本 `模拟生成标题：<正文前 12 码点>`（已有 `speakTitle` 的标题或非 `TEXT` 来源不调用 `generateTitle`），连接测试返回 `OK`，清洗返回保留全部块的 `{"drop":[],"headings":[],"quotes":[],"clean":{}}`。标准会话的文本/文件/网页/分享预览都是 `SUCCEEDED` 且 meta 带 `· LLM 清洗`：文本样本 2 段、文件样本 1 段、公众号 fixture 10 段、分享文本 1 段、loopback 雪球 fixture 6 段。
- 提取结果的句数/字数由 fixture 与规则分段共同决定；`RuleSegmenter` 只认中文/全角终止符与 `…`，英文句号不切句，短句按 12 字阈值合并，因此样本或 fixture 改动后要重新标定这里的断言。
- 微信公众号模板在 mock 路径 `mp.weixin.qq.com/s/...` 下由 `urlPattern` 匹配；雪球/知乎模板只按 host 匹配（`xueqiu.com`、`zhihu.com`、`zhuanlan.zhihu.com`），`127.0.0.1` fixture 走通用/可读性提取（雪球 fixture 标题为 HTML `<title>` 的 `雪球`，保留 `加入交流群` 等噪声并可能提示 `正文可能不完整`）。为保持生产 host 匹配边界，不放宽模板白名单或改 hosts/证书；真实 host 的模板提取和 loopback 不匹配由 `JsExtractorContractTest` 覆盖。
- 提取正文期间按钮文案会变 `正在提取…`；`dump_state.capture.isExtracting` 是更稳的等待条件。
