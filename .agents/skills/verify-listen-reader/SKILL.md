---
name: verify-listen-reader
description: 在真实 Android 模拟器上端到端验证 Listen Reader 应用（启动、资料库、采集、预览、播放、设置）；当需要证明改动在真实 WebView/Media3/TTS 链路上可用、留下可复核证据或复现设备端问题时使用。
---

本技能把 `docs/agents/verification.md` 的第三层「免改源码 E2E」变成 agent 可执行的脚本路径：构建隔离包、冷启动、驱动真实界面、固定位置取证、只拆自己启动的东西。三层阶梯与设备验证的背景仍以那份手册为准，本技能不复制它的全部内容。

## Launch

前置：JDK/Android SDK 可构建本仓库；`adb`、`hs`、`python3`、`curl`、`jq`、`ss`、`flock`、`setsid` 在 PATH；模拟器固定为 `$HOME/Android/Sdk/emulator/emulator`，AVD 固定为 `nmtest`（`$HOME/.android/avd/nmtest.ini`）。不要用旧的 `ANDROID_AVD_HOME=/home/cnife/.config/.android/avd` 或 AVD 名 `listen-reader-35`。

```bash
.agents/skills/verify-listen-reader/scripts/up.sh
```

`up.sh` 取会话锁、构建安装隔离包、启动或复用 `nmtest` 模拟器、起 mock、冷启动、注入端点与种子并写好证据；就绪以 `dump_state.library.isLoading=false`、`itemCount=1` 和 `hs ui` 的资料库锚点为准。失败会在本次 run 目录的 `up.log` 留档并回滚本次启动的进程，成功时把路径写进 `app/build/verification/.current-run`。

会话锁 `/tmp/listen-reader-emu.lock` 覆盖整个驱动过程，由 `up.sh` 取得、`down.sh` 释放；被占用时 `up.sh` 退出 75 并打印持有者。`up.sh` 成功返回后锁仍被本会话占着，其他 worktree 会退出 75。不要绕过它裸跑 `adb`/`emulator`，也不要自己删锁文件；先 `down.sh`。

不要用绕过锁的自造 `emu.sh`。如果锁被占时仍看到裸 `adb` 在跑，以 `doctor.sh` 报出的 holder 与端口归属为准，停下来处理。

## Doctor

```bash
.agents/skills/verify-listen-reader/scripts/doctor.sh
```

只读体检，不取锁、不启动/停止任何东西，可以在 `up.sh` 之前、运行中和另一个实例正在跑时执行；逐项打印 `ok`/`warn`/`FAIL`，最后一行是 `VERDICT: ready`（退出 0）或 `VERDICT: not-ready`（退出 1）。`up.sh` 结束时会自动跑一次并写 `doctor.txt`；非 ready 不代表脚本失败，只说明还有检查项没满足。

## Drive

先让 shell 知道本次会话：

```bash
eval "$(.agents/skills/verify-listen-reader/scripts/session.sh)"
```

它导出 `RUN_DIR`/`EVIDENCE_DIR`、`SERIAL`、`DEVICE`、`PKG`、`ADB`（`adb -s $SERIAL`）、`HS`、`MOCK_PORT`、`MOCK_URL`。之后所有读取状态的动作都用同一套广播：

`up.sh` 已在就绪前执行 `hs use`。如果手动重启了模拟器或 daemon 报 `no forwarded daemon`，先运行一次 `hs use`（单设备时自动选中）：`hs --device $SERIAL` 需要 daemon 已经转发到该设备，单独指定 serial 不会自动建立连接。

```bash
.agents/skills/verify-listen-reader/scripts/state.sh | jq .library
.agents/skills/verify-listen-reader/scripts/state.sh | jq '.capture, .player, .settings'
curl -s "http://127.0.0.1:$MOCK_PORT/healthz"
```

`state.sh` 内部依次做 `logcat -c`、发 `dump_state` 广播、轮询 `ListenReaderDebug:I` 的最后一行；广播本身是异步的，所以不要用 `am broadcast` 的退出码当结果。需要看原始行时直接读：`$ADB logcat -d -s ListenReaderDebug:I | grep dump_state | tail -n 1`。

默认 TTS 是本地 `mili-tts`（`mili-tts-zh-en-v0.3.0` / 音色 `林溪`），不经过 HTTP；`up.sh` 注入的 mock 端点用于 StepFun/千问、LLM 与更新检查。

`DebugControlReceiver` 只用于三件事：注入端点（`configure`）、种子资源（`seed_resource`）、读快照（`dump_state`），以及起始归零（`clear_state`）。终态必须由真实用户路径产生——不要用内部 setter、不要直接写数据库/偏好来伪造「已经可用」。

驱动一律用 `hs`：

```bash
hs ui                              # 当前可点节点的扁平表（文字/描述/类/坐标）
hs tap "添加内容"                  # 按文字或 content-desc 子串匹配，点最近的可点祖先
hs find '*[text="添加内容"]'       # 精确匹配单节点；tap 不接受不可点节点
hs wait "继续收听" --timeout 5000
hs fill 'class=EditText' '要朗读的文本'   # 原子 ACTION_SET_TEXT，支持中文
hs tap 712 1816                    # 数字标签必须用实时坐标（hs find 中心或截图）
hs see "$EVIDENCE_DIR/screen.png"  # 截图
```

`hs ui`/`hs find` 的坐标在结果行插入/消失或滚动后可能滞后一帧，`hs tap "文字"` 取实时树；数字标签不能用文字 tap，需用 `hs find` 的中心坐标或截图坐标。部分输入页先点占位文案/输入框聚焦再 `hs fill`，否则可能报 `set_text-rejected`。

选择器约束、导航等待与共享驱动约定见 `features/README.md`；能用 `dump_state` 断言的，不要靠界面文字。

功能地图与各功能的操作步骤见 `features/README.md`（资料库、采集、预览、播放、设置）。

一次典型闭环：`up.sh` → `doctor.sh` → 打开一个功能文件，按「Driving it with hs」执行其中一组动作 → `scripts/snap.sh player-playing` 取证 → `down.sh`。每完成一组动作就 `snap.sh`，不要等最后一次性补证据。

### 替身边界

mock server 代替 StepFun/千问 TTS、OpenAI 兼容 LLM 与 GitHub Release；默认本地 `mili-tts` 由 APK 内置 gguf/JNI 合成，不经过 mock HTTP，只能通过界面文案、`logcat -s MiliTts:I` 与音频缓存文件取证。模拟器代替真机。已在本机 `Google sdk_gphone64_x86_64 / Android 15 / API 35` 上验证。真机才会暴露的差异包括：真实 TTS 音色与延迟、真实 TLS/证书与端点鉴权、锁屏/通知栏 MediaSession 样式、系统文件选择器与厂商 ROM 布局、通知权限弹窗文案、性能与内存压力。本技能不验证真实供应商的计费、鉴权失败分支和真实 Release 下载；这些需要另行在真机/真实凭据下补证。

`scripts/mock-server.py` 的 `/v1/chat/completions` 按请求类型返回：标题生成请求返回单行纯文本（`模拟生成标题：<正文前 12 码点>`），连接测试返回 `OK`，清洗请求返回保留全部块的四字段块索引 JSON。标准会话可直接验证 `SUCCEEDED`、`LLM 清洗` 与纯文本标题；各功能文件按当前实际结果描述断言。

雪球/知乎模板只按 `location.host` 匹配，mock 的 `127.0.0.1` 页面不会触发；端到端会话走通用提取，模板匹配由 `JsExtractorContractTest` 覆盖，不放宽生产 host 白名单。

## Evidence

默认落在 `app/build/verification/` 下的本次 run 目录，目录名形如 `20261203T201500-a289748`。`app/build/` 被 `.gitignore` 的 `build/` 覆盖，位于 worktree 内；不要写 `/tmp`（重启即丢），也不要提交。

`up.sh` 在本次 run 目录固定留下启动日志、构建与安装输出、各步骤 `state-*.json`、就绪状态与 `healthz-*.json`、`library-ready.png`、`doctor.txt` 与 `session.env`；后者记录本次 run 的 id、pid、映射与锁 holder，供 `down.sh` 只拆自己的东西。

驱动过程中用 `scripts/snap.sh` 留一组证据：

```bash
.agents/skills/verify-listen-reader/scripts/snap.sh player-playing --note "播放后 4 段全部 READY"
```

它创建 `$RUN_DIR/001-player-playing/`（序号自增），里面是 `screen.png`、`ui.txt`、`state.json`、`healthz.json`、`debug.log`、`note.txt`，并打印目录。`down.sh` 不删除 run 目录；清理后证据仍在。

报告里贴可复核的原始行，而不是结论词：`dump_state` 的字段、`GET /healthz` 的 JSON、mock 日志的 `START active=…`/`END`/`RELEASE`、截图路径与你看图得出的具体判断。`down.sh` 之后 `README` 或后续对话仍可按路径打开这些文件。

`down.sh` 会删除 `.current-run`，并把本次目录写进 `app/build/verification/.last-run`；会话结束后找不到当前 run 时看这个指针。

## Cleanup

```bash
.agents/skills/verify-listen-reader/scripts/down.sh
```

只拆本次 `up.sh` 启动/改动的东西（应用、样本文件、飞行模式、自己加的 reverse 映射、隔离包、本次 mock 与模拟器、锁 holder 与 `.current-run`）。

它**不**删除本次 run 目录，也不会停复用的模拟器、别人的 mock、Gradle daemon 或 `hs` daemon。没有会话记录时只提示并退出 0，不会按模式 `pkill`。

`up.sh` 中途失败时 trap 会做同样的资源回滚并保留 `up.log`；之后再跑一次 `down.sh` 是幂等的（没有会话记录时只提示），可用来确认没有残留。清理后自查：

```bash
adb devices                          # 本次启动的 emulator 应消失
ss -lptn 'sport = :18080'            # 应为空
ls "$(cat app/build/verification/.last-run)"   # 证据仍在
git status --porcelain               # 不应有源码或构建脚本改动
```

## Helpers

| 脚本 | 用法 | 作用 |
| --- | --- | --- |
| `scripts/up.sh` | 无参数 | 取锁、构建隔离包、起模拟器与 mock、冷启动、注入端点与种子、就绪判定、写证据；锁被占用退出 75 |
| `scripts/doctor.sh` | 无参数 | 只读体检，`VERDICT: ready/not-ready`，退出 0/1 |
| `scripts/session.sh` | `eval "$(.agents/skills/verify-listen-reader/scripts/session.sh)"` | 输出本次 run 的变量（`RUN_DIR`、`SERIAL`、`DEVICE`、`PKG`、`ADB`、`HS`、`MOCK_PORT`、`MOCK_URL`） |
| `scripts/state.sh` | `state.sh`，输出交给 `jq` | 发 `dump_state` 广播并打印单行 JSON（会先清 logcat） |
| `scripts/snap.sh` | `snap.sh <label> [--note "…"]` | 把截图、`hs ui`、`dump_state`、`/healthz`、debug log 写进 `$RUN_DIR/<seq>-<label>/` |
| `scripts/down.sh` | 无参数 | 只拆本次资源并释放锁，保留证据 |

所有脚本用 `bash`，通过 `$SKILL_DIR/../../..` 定位仓库根，可在任意 worktree 内从仓库根或别处用绝对路径调用。依赖 `flock` 的会话锁文件固定 `/tmp/listen-reader-emu.lock`（`LR_LOCK_FILE` 可覆盖），端口固定 18080（`LR_MOCK_PORT` 可覆盖，但不建议——应用注入的端点与 reverse 都按它生成）。

`hs` daemon 默认监听 `tcp:9008`，是本机共享的；`down.sh` 不断它。模拟器被杀后 daemon 可能短暂保留旧连接，下一次 `hs ui` 会重连。
