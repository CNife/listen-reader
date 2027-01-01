# 功能地图

每个文件对应一个用户可感知的功能，路由取自 `ui/nav/AppNavHost.kt`。文件结构固定四个二级标题：`Sub-features`、`How to get to it (user POV)`、`Driving it with hs`、`Gotchas`。`Driving it with hs` 里的每条动作都配了确切命令与可观察终态；终态优先用 `dump_state` 字段断言，其次用 `hs ui` 的可见节点。

| 功能 | 路由 | 文件 |
| --- | --- | --- |
| 资料库 | `library` | `library.md` |
| 采集（网页 / 文本 / 文件） | `capture` | `capture.md` |
| 采集预览与保存 | `preview` | `preview.md` |
| 播放 | `player/{resourceId}` | `player.md` |
| 设置 | `settings` | `settings.md` |

跑任何文件之前：

```bash
eval "$(.agents/skills/verify-listen-reader/scripts/session.sh)"
V=.agents/skills/verify-listen-reader
$V/scripts/state.sh | jq '{library, player, capture}'
curl -s "http://127.0.0.1:$MOCK_PORT/healthz"
```

约定：

- 同一时刻只有一个验证实例。命令都假定 `up.sh` 已成功、锁被本会话持有。
- `hs tap "<文字>"` 是子串匹配，会命中最近的可点祖先；导航后的 1–3 秒内树可能还是上一屏，先 `hs ui` 找到本屏锚点再操作，并对紧跟导航的动作加 `--retries 5 --retry-delay 500`。
- 文档里的坐标来自 `nmtest`（1080×2400，density 420）。换 AVD 后坐标失效，则按当次树/截图取；文字选择器优先。
- `hs ui`/`hs find` 的节点坐标在结果行插入/消失或滚动后可能滞后一帧，`hs tap "文字"` 取实时树；数字选项（如预取的 `2`/`4`/`6`/`8`）不能按文字 tap（会被当成坐标），需用 `hs find '*[text="6"]'` 的中心坐标或截图坐标，并在页面无动态结果行时测。
- 设置页默认服务是本地 `mili-tts`（不经过 mock HTTP）；StepFun/千问与 LLM/更新仍由 mock 覆盖。仓库共享的 `scripts/mock-server.py` 的 LLM 响应仍是 #67 前的旧格式，标准会话下 L2 清洗恒为 `FAILED` 并回退规则分段；详见 `capture.md` 与 `preview.md`。
- 每条动作后可以 `$V/scripts/snap.sh library-search-clear` 留证据（标签自取）；功能文件不再重复写取证细节。
- 应用没有开 `testTagsAsResourceId`，`hs ui` 的 `resource-id` 全空；不要写 `#capture-url-input` 这类选择器。
