# 资料库

## Sub-features

- 页眉：`听我读` 与 `N 篇`（加载时显示 `正在加载…`，正文顶部同时显示进度条与 `正在加载`，不阻塞底部按钮），右侧 `搜索` 与 `设置` 两个图标（content-desc）。
- 错误提示条：`state.error != null` 时显示 `出错`、错误文案与 `重试` 按钮。
- 更新提示条：`发现新版本 v<version>`（mock 默认 `v0.3.0`）、`去更新`、`忽略`；`忽略` 后该版本不再提示，`dump_state.settings.update.ignored=true`。
- `继续收听` 卡片：最近打开的资源、副标题 `<来源> · <percent>%`、进度条与 `播放` 按钮（卡片从全量资源解析，不受搜索和筛选过滤影响）。
- 搜索：放大镜展开输入框（占位 `搜索标题或来源`），按标题/来源过滤；无结果时 `0 篇`、`没有匹配的内容`、`换个词，或清除筛选。`、`清除筛选`，输入非空时右侧显示 `清除搜索`。
- 来源筛选：`全部` / `网页` / `文本`（仅粘贴文本） / `文件`（导入的文本文件），按 `SourceKind` 精确匹配；列表按创建时间倒序排列。
- 资源行：来源色块（网页 / 粘贴文本 / 文件 三种色块）、标题、`<来源> · <相对时间>`、进度百分比 > 0 时的行内进度条与百分比、`删除` 图标。
- 删除确认弹窗：`删除这篇内容？`、`会删除朗读文稿、缓存音频和原文快照，无法恢复。`、`取消`、`删除`。
- 无匹配态：`没有匹配的内容`、`换个词，或清除筛选。`、`清除筛选`。
- 空态：`还没有内容`、`粘贴一篇长文、导入文本文件，或输入网页链接。提取后会生成语音。`。
- 底部主按钮 `添加内容`，进入采集。

## How to get to it (user POV)

应用启动即资料库（`Routes.LIBRARY` 是 start destination）。在播放页、采集页、设置页点左上角 `返回`（content-desc）会回到这里；资料库再按返回会退出到桌面。用户点资源行或 `继续收听` 进入播放，点 `添加内容` 进入采集，点右上角齿轮进设置。

## Driving it with hs

先按 `README.md` 完成会话初始化（`eval "$(.agents/skills/verify-listen-reader/scripts/session.sh)"` 并设置 `V=.agents/skills/verify-listen-reader`）。

确认当前在资料库，记下锚点（`up.sh` 自动更新检查命中 mock 时，更新提示条位于页眉下方）：

```bash
hs ui | head -30          # 应看到 听我读、N 篇、全部/网页/文本/文件、添加内容
$V/scripts/state.sh | jq '.library'
# {isLoading:false, itemCount:1, continueId:"…", error:null}
```

搜索到无结果、清除并收起搜索框：

```bash
hs tap "搜索"
sleep 2
hs ui | grep "搜索标题或来源"                              # 输入框已展开
hs fill 'class=EditText' 'zzz'
sleep 2
$V/scripts/state.sh | jq '.library'                        # itemCount=0，continueId 仍非空
hs ui >/dev/null; hs ui | grep -E "0 篇|没有匹配的内容|清除筛选|清除搜索|继续收听"
hs tap "清除搜索" --retries 5 --retry-delay 500
sleep 2
$V/scripts/state.sh | jq '.library.itemCount'              # 1
hs tap "搜索"                                              # 再次点放大镜收起输入框
sleep 2
hs ui >/dev/null; hs ui | grep -q "搜索标题或来源" && echo still-open || echo collapsed
```

按来源筛选（种子资源为 `SourceKind.TEXT`，因此 `网页`/`文件` 初始为 0）：

```bash
hs tap "网页"
sleep 2
$V/scripts/state.sh | jq '.library.itemCount'              # 0（若已保存过网页资源则为其数量）
hs ui | grep -E "没有匹配的内容|换个词，或清除筛选。|清除筛选"
hs tap "清除筛选" --retries 5 --retry-delay 500
sleep 2
$V/scripts/state.sh | jq '.library.itemCount'              # 1

hs tap "文本"
sleep 2
$V/scripts/state.sh | jq '.library.itemCount'              # 1（粘贴文本）

hs tap "文件"
sleep 2
$V/scripts/state.sh | jq '.library.itemCount'              # 0（未保存文件资源时；保存文件后为其数量）
hs ui | grep -E "没有匹配的内容|清除筛选"

hs tap "全部"
sleep 2
$V/scripts/state.sh | jq '.library.itemCount'              # 1
```

打开继续收听（播放页锚点已改为标题与 `N 段` 信息，见 `player.md`）：

```bash
hs tap "继续收听"
sleep 3
hs ui | grep -E "验证种子文章|4 段|1 / 4"
$V/scripts/state.sh | jq '{title:.player.title, segs:.player.segmentCount, isPlaying:.player.isPlaying}'
# 验证种子文章, 4, false（不自动出声）
```

删除弹窗（先取消再确认删除，删至 0 条即进入空态）与恢复种子：

```bash
hs ui | grep -E "删除|验证种子文章"                         # 确认要删的行与删除图标坐标
hs tap "删除"
sleep 2
hs ui | grep -E "删除这篇内容？|取消|删除"                  # 确认弹窗
hs tap "取消"
sleep 2
$V/scripts/state.sh | jq '.library.itemCount'               # 数量不变

hs tap "删除"
sleep 2
hs ui | grep -q "删除这篇内容？"
hs tap "删除"
sleep 2
$V/scripts/state.sh | jq '{items:.library.itemCount, continueId:.library.continueId, player:.player.resourceId}'
# 删完最后一条后为 0, null, null
hs ui | grep -E "0 篇|还没有内容|粘贴一篇长文|添加内容"       # 空态文案 + 底部按钮

# 恢复种子（不破坏 mock 端点；不要在同会话中用 clear_state 代替，见 Gotchas）
$ADB shell am broadcast -a com.cnife.listenreader.DEBUG_CONTROL -p "$PKG" \
  --es cmd seed_resource --es title "验证种子文章" --ez open false
sleep 2
$V/scripts/state.sh | jq '.library.itemCount'               # 1
hs ui >/dev/null; sleep 2
hs ui | grep -E "继续收听|验证种子文章"                     # 卡片与列表行出现
```

忽略更新提示：

```bash
hs ui | grep "发现新版本"
hs tap "忽略"
sleep 2
$V/scripts/state.sh | jq '.settings.update.ignored'         # true
hs ui >/dev/null; hs ui | grep -q "发现新版本" && echo still-visible || echo hidden
```

## Gotchas

- `query` 与 `filter` 保存在服务层，不会因为去播放页/设置页再回来而重置；搜索框展开态 `searchExpanded` 是 `LibraryScreen` 局部状态，从子页面返回后会被收起，此时树里没有 `清除搜索` 按钮。开始一组断言前先 `hs tap "全部"`；若需清空残留搜索词，先点页眉 `搜索` 展开再点一次 `搜索`（或直接点无结果态的 `清除筛选`）。
- `dump_state.library` 只导出 `isLoading`、`itemCount`、`continueId`、`error`，没有 `query`/`filter`；筛选结果用 `itemCount` 与空态/列表文字断言。
- 搜索框收起后筛选标签与资源行整体上移，`hs tap "网页"` 若命中收起前的旧坐标会误点下方的资源行；收起搜索框后先 `sleep 2` 并刷新 `hs ui` 再点下方标签。
- `clear_state` 会清空资料库、清空 `DEBUG_PREFS` 并将 `stepFunEndpoint` / `qwenEndpoint` / `updateEndpoint` 重置回生产默认值；`ttsModel`、`voice`、Key、主题、预取等 DataStore 设置保留。同会话验证空态应通过界面 `删除` 完成；如确需调用 `clear_state`，之后必须重新 `configure` 指向 mock（必要时重启应用），否则后续 TTS/更新验证会丢失 mock 端点。
- `继续收听` 卡片标题和资源行标题是两段同名文字（`验证种子文章`）；`hs tap "验证种子文章"` 命中其中较优的一个，两者都进播放页。需要区分时用 `hs ui` 的行坐标点。
- 搜索输入框展开后，列表与图标整体下移；填空后 `hs ui` 常常还返回上一帧（没有 `清除搜索`），下一次调用才会更新。`hs tap "清除搜索" --retries 5 --retry-delay 500` 比一次 tap 稳。
- `删除` 同时是行内图标和弹窗确认按钮的文字。第一次点开弹窗，第二次点确认；有多个资源时先确认行坐标，避免删错。
- 更新提示来自 mock 的 `0.3.0` 与 debug 包的 `0.1.0` 比较；改 `--release-version` 或 `versionName` 后文案会变，`发现新版本 v…` 不要写死。手动 `检查更新` 会清除 `ignored` 标记（见 `settings.md`）。
- 资料库是导航栈底，返回会退出应用；从子页面回来时不要连按返回。
- `seed_resource` 创建的是 `SourceKind.TEXT` 资源，且 `lastOpenedAt=now`，所以 `继续收听` 初始就显示 `粘贴文本 · 25%`（4 段种子、当前段 0）。
