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

`up.sh` 按顺序做这些事，失败会在本次 run 目录的 `up.log` 留下现场并回滚本次启动的进程：

1. 取会话锁 `/tmp/listen-reader-emu.lock`；已被占用时直接退出 75，并打印持有者的 run-id/worktree/pid（「另一个实例在跑」）。
2. 复用一个已在运行的 `emulator-*`（要求其 AVD 是 `nmtest`，`down.sh` 不会关它），否则用 `-no-window -no-audio -no-boot-anim -no-snapshot -gpu swiftshader_indirect` 启动 `nmtest` 并等 `sys.boot_completed=1`。
3. 构建 `:app:assembleDebug -PappIdSuffix=.nmtest`，校验 `output-metadata.json` 的 `applicationId` 是 `com.cnife.listenreader.nmtest`，安装。
4. `pm clear` 得到空数据目录；预授权 `POST_NOTIFICATIONS`；开启飞行模式阻断首次启动对生产更新端点的访问；建立 `adb reverse tcp:18080 tcp:18080`。
5. `setsid` 起 `scripts/mock-server.py --port 18080 --tts-delay-ms 300`，等 `GET /healthz` 成功。
6. 冷启动应用，等 `dump_state.library.isLoading=false`（数据库初始化完成），执行 `clear_state` 再归零。
7. 用 `DebugControlReceiver configure` 把 StepFun/千问/LLM/更新端点指向 mock，重启让构造期读取的端点生效；写入一条 `seed_resource`（4 段），等资料库出现该资源。
8. 就绪判断以状态和界面节点为准：`dump_state.library.isLoading=false`、`itemCount=1`，且 `hs ui` 能看到 `听我读`、`继续收听`、`添加内容`；另外等 mock 的自动更新检查写入 `releaseVersion=0.3.0`（拿不到只记 WARN）。
9. 把 `up.log`、`build.log`、`install.log`、`state-*.json`、`healthz-*.json`、`dump-state-ready.json`、`library-ready.png`、`doctor.txt` 写进本次 run 目录，并把路径写进 `app/build/verification/.current-run`。

「同一时刻只有一个实例」靠会话锁覆盖整个驱动过程，不只是 Gradle 任务：`up.sh` 取锁后由一个 `setsid sleep` 持有锁 fd，`down.sh` 才释放。因此 `up.sh` 成功返回后锁仍然被本会话占着，其他 worktree 的 `up.sh` 会退出 75。不要绕过它裸跑 `adb`/`emulator`，也不要自己删锁文件；先 `down.sh`。

不要再用过去并行 worktree 里那种只包一层 Gradle 的自造 `emu.sh`；它只锁任务、裸 `adb` 仍会互抢。本技能不提供、也不需要那个脚本。

`flock` 只串行化遵守它的进程；如果锁被占时仍看到裸 `adb` 在跑，以 `doctor.sh` 报出的 holder 与端口归属为准，停下来处理，不要并行继续。

## Doctor

```bash
.agents/skills/verify-listen-reader/scripts/doctor.sh
```

只读体检，不取锁、不启动/停止任何东西，可以在 `up.sh` 之前、运行中和另一个实例正在跑时执行。它逐项打印 `ok`/`warn`/`FAIL`：

- 工具、模拟器二进制、`nmtest.ini`、当前设备与 boot 状态、AVD 名
- 会话锁是否被本会话持有，或「另一个实例在跑：run/worktree/pid」
- 包是否安装、`versionName`
- 端口 18080 的监听 pid 与命令、`/healthz`、`adb reverse --list`
- 应用是否响应 `dump_state`、端点是否是 mock、`library.isLoading`
- 当前 run 目录与文件数

最后一行是 `VERDICT: ready`（退出 0）或 `VERDICT: not-ready`（退出 1）。`up.sh` 结束时会自动跑一次并写 `doctor.txt`；非 ready 不代表脚本失败，只说明还有检查项没满足。

## Drive

先让 shell 知道本次会话：

```bash
eval "$(.agents/skills/verify-listen-reader/scripts/session.sh)"
```

它导出 `RUN_DIR`/`EVIDENCE_DIR`、`SERIAL`、`PKG`、`ADB`（`adb -s $SERIAL`）、`HS`、`MOCK_URL`。之后所有读取状态的动作都用同一套广播：

`up.sh` 已在就绪前执行 `hs use`。如果手动重启了模拟器或 daemon 报 `no forwarded daemon`，先运行一次 `hs use`（单设备时自动选中）：`hs --device $SERIAL` 需要 daemon 已经转发到该设备，单独指定 serial 不会自动建立连接。

```bash
.agents/skills/verify-listen-reader/scripts/state.sh | jq .library
.agents/skills/verify-listen-reader/scripts/state.sh | jq '.capture, .player, .settings'
curl -s "http://127.0.0.1:$MOCK_PORT/healthz"
```

`state.sh` 内部依次做 `logcat -c`、发 `dump_state` 广播、轮询 `ListenReaderDebug:I` 的最后一行；广播本身是异步的，所以不要用 `am broadcast` 的退出码当结果。需要看原始行时直接读：`$ADB logcat -d -s ListenReaderDebug:I | grep dump_state | tail -n 1`。

`DebugControlReceiver` 只用于三件事：注入端点（`configure`）、种子资源（`seed_resource`）、读快照（`dump_state`），以及起始归零（`clear_state`）。终态必须由真实用户路径产生——不要用内部 setter、不要直接写数据库/偏好来伪造「已经可用」。

驱动一律用 `hs`：

```bash
hs ui                              # 当前可点节点的扁平表（文字/描述/类/坐标）
hs tap "添加内容"                  # 按文字或 content-desc 子串匹配，点最近的可点祖先
hs find '*[text="添加内容"]'       # 精确匹配单节点；tap 不接受不可点节点
hs wait "继续收听" --timeout 5000
hs fill 'class=EditText' '要朗读的文本'   # 原子 ACTION_SET_TEXT，支持中文
hs tap 541 1770                    # 数字标签必须用当次 hs ui 坐标
hs see "$EVIDENCE_DIR/screen.png"  # 截图
```

选择器约束：界面里有大量 Compose `Modifier.testTag`（`library-new`、`capture-url-input`、`player-voice` 等），但应用没有开启 `testTagsAsResourceId`，所以 `hs ui` 里 `resource-id` 是空的，**不能**按 `#library-new` 或资源 id 选。可用的只有可见文字、`contentDescription`（显示为 `View "设置"` 这类）、控件类与坐标。`TextView[...]` 这类类名谓词在 `find` 里不稳定，精确匹配统一用 `*[text="…"]`。

界面快照有延迟：导航、布局位移（收起搜索栏、展开 DocumentsUI 抽屉、新增测试结果行）或状态写入后的 1–3 秒内，`hs tap` 可能仍按上一帧的树匹配到旧坐标（例如资料库的「粘贴文本 · 25%」卡片命中导航栏的「粘贴文本」标签，或收起搜索栏后旧的「网页」坐标误点下方资源行）；部分 Compose 静态文案节点（如设置页预取说明）在无障碍树中也可能滞后于屏幕渲染。每次导航或布局变化后先 `hs ui` 刷新并确认本屏独有锚点（`网页链接`、`正在朗读`、`预览`），再执行下一步；对紧跟导航的 tap 用 `--retries 5 --retry-delay 500`，并在读取界面断言前重新 `hs ui`。能用 `dump_state` 断言的，不要靠界面文字。

功能地图（每条用户动作、确切命令、可观察终态都在对应文件）：

| 功能 | 路由 | 文件 |
| --- | --- | --- |
| 资料库：继续收听、搜索、筛选、删除、更新提示 | `library` | `features/library.md` |
| 采集：网页 / 粘贴文本 / 文件导入 | `capture` | `features/capture.md` |
| 采集预览：L2 清洗、编辑、保存 | `preview` | `features/preview.md` |
| 播放：语段、播放/暂停、上下句、倍速、音色、跟随、睡眠定时 | `player/{resourceId}` | `features/player.md` |
| 设置：朗读服务、凭据、播放偏好、LLM、主题、维护 | `settings` | `features/settings.md` |

一次典型闭环：`up.sh` → `doctor.sh` → 打开一个功能文件，按「Driving it with hs」执行其中一组动作 → `scripts/snap.sh player-playing` 取证 → `down.sh`。每完成一组动作就 `snap.sh`，不要等最后一次性补证据。

### 替身边界

mock server 代替 StepFun/千问 TTS、OpenAI 兼容 LLM 与 GitHub Release；模拟器代替真机。已在本机 `Google sdk_gphone64_x86_64 / Android 15 / API 35` 上验证。真机才会暴露的差异包括：真实 TTS 音色与延迟、真实 TLS/证书与端点鉴权、锁屏/通知栏 MediaSession 样式、系统文件选择器与厂商 ROM 布局、通知权限弹窗文案、性能与内存压力。本技能不验证真实供应商的计费、鉴权失败分支和真实 Release 下载；这些需要另行在真机/真实凭据下补证。

## Evidence

默认落在 `app/build/verification/` 下的本次 run 目录，目录名形如 `20261203T201500-a289748`。`app/build/` 被 `.gitignore` 的 `build/` 覆盖，位于 worktree 内，符合 no-mistakes 的写入边界；不要写 `/tmp`（重启即丢），也不要提交。

`up.sh` 固定留下：

| 文件 | 内容 |
| --- | --- |
| `up.log` | 全流程命令与判定 |
| `build.log` / `install.log` | Gradle 与安装输出 |
| `state-clear.json` / `state-configure.json` / `state-seed.json` | 广播返回的单行 JSON |
| `dump-state-ready.json` / `healthz-*.json` | 就绪时的应用状态与 mock 计数 |
| `library-ready.png` | 冷启动后的资料库截图 |
| `doctor.txt` | 就绪时的体检结果 |
| `session.env` | 本次 run 的 id、pid、映射、锁 holder；`down.sh` 据此只拆自己的东西 |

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

只拆本次 `up.sh` 启动/改动的东西，顺序是：停应用、删 `/sdcard/Download/lr-verify-sample.txt`、恢复飞行模式、`adb reverse --remove tcp:18080`（只移除自己加的那条映射，不用 `--remove-all`）、卸载 `com.cnife.listenreader.nmtest`、按记录的 pid 与命令行停掉本次的 mock、`adb emu kill` 掉本次启动的模拟器、杀掉锁 holder 并删除 owner 文件与 `.current-run`。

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
| `scripts/session.sh` | `eval "$(.agents/skills/verify-listen-reader/scripts/session.sh)"` | 输出本次 run 的变量（`RUN_DIR`、`SERIAL`、`PKG`、`ADB`、`HS`、`MOCK_URL`） |
| `scripts/state.sh` | `state.sh`，输出交给 `jq` | 发 `dump_state` 广播并打印单行 JSON（会先清 logcat） |
| `scripts/snap.sh` | `snap.sh <label> [--note "…"]` | 把截图、`hs ui`、`dump_state`、`/healthz`、debug log 写进 `$RUN_DIR/<seq>-<label>/` |
| `scripts/down.sh` | 无参数 | 只拆本次资源并释放锁，保留证据 |

所有脚本用 `bash`，通过 `$SKILL_DIR/../../..` 定位仓库根，可在任意 worktree 内从仓库根或别处用绝对路径调用。依赖 `flock` 的会话锁文件固定 `/tmp/listen-reader-emu.lock`（`LR_LOCK_FILE` 可覆盖），端口固定 18080（`LR_MOCK_PORT` 可覆盖，但不建议——应用注入的端点与 reverse 都按它生成）。

`hs` daemon 默认监听 `tcp:9008`，是本机共享的；`down.sh` 不断它。模拟器被杀后 daemon 可能短暂保留旧连接，下一次 `hs ui` 会重连。
