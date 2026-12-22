## 架构不变量

- **单一状态编排**：`service/` 是唯一状态编排层，默认运行在 `Dispatchers.Main.immediate`。数据层、网络与文件 IO 的异常必须在 `service/` 捕获并写入用户当时可见的 `State.error`；初始化、打开资源、刷新资料库、设置写入等兄弟入口共用同一兜底。
- **IO 走 suspend**：阻塞 API 改为 suspend，由协程调度；`service/` 不使用 `runBlocking`。
- **推导状态同步**：新增「当前预览/当前资源」这类推导字段时，所有生成新预览或切换资源的路径都同步更新它。

## 上下文指针

- **验证与设备调试**：自验证阶梯（JVM 基线、视觉快照、免改源码 E2E）、`hs` 驱动与清理步骤见 `docs/agents/verification.md`；真实模拟器端到端验证走 `.agents/skills/verify-listen-reader/SKILL.md`。
- **领域建模与架构取舍**：术语见 `GLOSSARY.md`，决策见 `docs/adr/`，消费约定见 `docs/agents/domain.md`。
- **需求与缺陷单**：GitHub Issues @ `CNife/listen-reader`，查询、认领、阻塞关联与 Wayfinder 地图见 `docs/agents/issue-tracker.md`。
- **设计与调研**：`DESIGN.md`（Notion 参考）、`docs/design/`（历史设计稿）、`docs/research/`（TTS 选型与网页提取调研）。
- **发布与自动化契约**：功能分支提交后运行 `no-mistakes axi run --intent "<本次要达成的目标>"`，PR 经潭渊批准后合并；规则见 `.no-mistakes.yaml`，CI 与发版见 `.github/workflows/`，提交门禁见 `.githooks/pre-commit`。
