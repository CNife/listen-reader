# Listen Reader

本地优先的 Android 朗读应用：采集网页、文本或文本文件，经 LLM 清洗分段与 TTS 合成后交给 Media3 后台播放，数据与密钥都只存在本机。

## 工作区

- 门禁单一入口见 `justfile`：提交前运行 `just check-fast`（`.githooks/pre-commit` 调同一脚本；Gradle 同步时自动写入 `core.hooksPath`，也可运行 `just setup`），推送或合入前运行 `just check-full`（含 `ael-check`）；`gh signoff` 要求提交已推送且会写入远端状态，因此在 `check-full` 之外单独执行。
- 交付走功能分支 + PR：`just check-full` 通过并推送功能分支后执行 `gh signoff` 完成本地签核；CI 见 `.github/workflows/ci.yml`（PR 与 main push 跑 `check-fast`、`ael`，`lint`、`test`、`build` 仅在合入 main 后的 push CI 运行，另有 `.github/dependabot.yml` 依赖巡检），main 必需检查为 `check-fast`、`ael` 与 `signoff`，经潭渊批准后合并。
- 发版推 `vX.Y.Z` tag，由 `.github/workflows/release.yml` 构建校验并发布 GitHub Release；流程细则见 `docs/agents/release.md`。
- `README.md` 面向用户，仅在显式文档任务或发版前集中修订，不随代码 PR 顺手修改。

## 架构不变量

- **单一状态编排**：`service/` 是唯一状态编排层，默认运行在 `Dispatchers.Main.immediate`。数据层、网络与文件 IO 的异常必须在 `service/` 捕获并写入用户当时可见的 `State.error`；初始化、打开资源、刷新资料库、设置写入等兄弟入口共用同一兜底。
- **IO 走 suspend**：阻塞 API 改为 suspend，由协程调度；`service/` 不使用 `runBlocking`。
- **推导状态同步**：新增「当前预览/当前资源」这类推导字段时，所有生成新预览或切换资源的路径都同步更新它。

## 上下文指针

- **验证与设备调试**：自验证阶梯（JVM 基线、视觉快照、免改源码 E2E）、`hs` 驱动与清理步骤见 `docs/agents/verification.md`；真实模拟器端到端验证走 `.agents/skills/verify-listen-reader/SKILL.md`。
- **领域建模与架构取舍**：探索代码、讨论概念或命名（代码、测试、issue）前先读 `GLOSSARY.md`，沿用词表术语并避开禁用同义词；组件边界、架构不变量、编码约定与视觉设计语言决策统一以 `.ael/system.k` 为准（`ael map`、`ael contract <file>`，改动后跑 `just ael-check` 并按需 `ael pin`）；输出与其冲突时显式指出；新术语或用词冲突按 `domain-modeling` 当场确认并更新。
- **需求与缺陷单**：GitHub Issues @ `CNife/listen-reader`，查询、认领、阻塞关联与 Wayfinder 地图见 `docs/agents/issue-tracker.md`。
- **设计与调研**：`docs/design/`（历史设计稿）、`docs/research/`（TTS 选型与网页提取调研）。
- **发版与客户端更新检查**：发版流程、签名 secrets、版本规则与检查更新契约见 `docs/agents/release.md`。
