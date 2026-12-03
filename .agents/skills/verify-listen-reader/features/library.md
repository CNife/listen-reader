# 资料库

## Sub-features

- 页眉：`听我读` 与 `N 篇`（加载时显示 `正在加载…`），右侧 `搜索` 与 `设置` 两个图标（content-desc）。
- 更新提示条：`发现新版本 v0.3.0`、`去更新`、`忽略`；`忽略` 后该版本不再提示，`dump_state.settings.update.ignored=true`。
- `继续收听` 卡片：最近打开的资源、进度条与 `播放` 按钮。
- 搜索：放大镜展开输入框（占位 `搜索标题或来源`），按标题/来源过滤；无结果时 `0 篇`、`没有匹配的内容`、`清除筛选`，右侧 `清除搜索`。
- 筛选：`全部` / `网页` / `文本` / `已缓存`。
- 资源行：标题、`来源 · 相对时间`、进度百分比、`删除` 图标。
- 删除确认弹窗：`删除这篇内容？`、`会删除朗读文稿、缓存音频和原文快照，无法恢复。`、`取消`、`删除`。
- 空态：`还没有内容` 与引导文案。
- 底部主按钮 `添加内容`，进入采集。

## How to get to it (user POV)

应用启动即资料库（`Routes.LIBRARY` 是 start destination）。在播放页、采集页、设置页点左上角 `返回`（content-desc）会回到这里；资料库再按返回会退出到桌面。用户点资源行或 `继续收听` 进入播放，点 `添加内容` 进入采集，点右上角齿轮进设置。

## Driving it with hs

先进入会话：

```bash
eval "$(.agents/skills/verify-listen-reader/scripts/session.sh)"
V=.agents/skills/verify-listen-reader
```

确认当前在资料库，记下锚点：

```bash
hs ui | head -20          # 应看到 听我读、N 篇、添加内容
$V/scripts/state.sh | jq '.library'
```

空态与恢复种子（会清掉本次 run 已有的资源，之后要重新 seed）：

```bash
$ADB shell am broadcast -a com.cnife.listenreader.DEBUG_CONTROL -p "$PKG" --es cmd clear_state
sleep 2
$V/scripts/state.sh | jq '.library'                       # {"isLoading":false,"itemCount":0,...}
hs ui | grep -E "还没有内容|添加内容"                      # 空态文案 + 底部按钮
$ADB shell am broadcast -a com.cnife.listenreader.DEBUG_CONTROL -p "$PKG" \
  --es cmd seed_resource --es title "验证种子文章" --ez open false
sleep 2
$V/scripts/state.sh | jq '.library.itemCount'             # 1
hs ui | grep -E "继续收听|验证种子文章"                    # 卡片与列表行出现
```

搜索到无结果再清除：

```bash
hs tap "搜索"
sleep 2
hs ui | grep "搜索标题或来源"                              # 输入框已展开
hs fill 'class=EditText' 'zzz'
sleep 2
$V/scripts/state.sh | jq '.library.itemCount'              # 0
hs ui | grep -E "0 篇|没有匹配的内容|清除搜索"              # 界面进入无结果态；第一次 ui 可能还是旧树，再读一次
hs tap "清除搜索" --retries 5 --retry-delay 500
sleep 2
$V/scripts/state.sh | jq '.library.itemCount'              # 1
hs ui | grep "验证种子文章"                                # 列表恢复
```

按来源筛选：

```bash
hs tap "网页"
sleep 2
$V/scripts/state.sh | jq '.library.itemCount'              # 种子是文本：0（若已保存过网页资源则为其数量）
hs ui | grep -E "没有匹配的内容|清除筛选"
hs tap "全部"
sleep 2
$V/scripts/state.sh | jq '.library.itemCount'              # 1
```

打开继续收听：

```bash
hs tap "继续收听"
sleep 3
hs ui | grep "正在朗读"                                    # 播放页锚点
$V/scripts/state.sh | jq '{title:.player.title, segs:.player.segmentCount}'   # 验证种子文章, 4
```

删除一条资源：

```bash
hs ui | grep -E "删除|验证种子文章"                         # 确认要删的行与删除图标坐标
hs tap "删除"
sleep 2
hs ui | grep -E "删除这篇内容？|取消|删除"                  # 确认弹窗
hs tap "删除"
sleep 2
$V/scripts/state.sh | jq '.library.itemCount'               # 原来的值减 1；减到 0 时界面显示 还没有内容
```

忽略更新提示：

```bash
hs ui | grep "发现新版本"
hs tap "忽略"
sleep 2
$V/scripts/state.sh | jq '.settings.update.ignored'         # true
hs ui | grep -c "发现新版本"                                # 0（提示条消失，列表上移）
```

## Gotchas

- 筛选与搜索是界面状态，不会因为去播放页再回来而重置。开始一组断言前先 `hs tap "全部"` 并用 `清除搜索` 清空，否则会误判「0 篇」。
- `继续收听` 卡片标题和资源行标题是两段同名文字（`验证种子文章`）；`hs tap "验证种子文章"` 命中其中较优的一个，两者都进播放页。需要区分时用 `hs ui` 的行坐标点。
- 搜索输入框展开后，列表与图标整体下移；填空后 `hs ui` 常常还返回上一帧（没有 `清除搜索`），下一次调用才会更新。`hs tap "清除搜索" --retries 5 --retry-delay 500` 比一次 tap 稳。
- `删除` 同时是行内图标和弹窗确认按钮的文字。第一次点开弹窗，第二次点确认；有多个资源时先确认行坐标，避免删错。
- 更新提示来自 mock 的 `0.3.0` 与 debug 包的 `0.1.0` 比较；改 `--release-version` 或 `versionName` 后文案会变，`发现新版本 v…` 不要写死。
- 资料库是导航栈底，返回会退出应用；从子页面回来时不要连按返回。
- 应用没有开 `testTagsAsResourceId`，`library-new`、`library-settings` 这些 testTag 在 `hs ui` 里不可见，只能用文字/描述/坐标。
