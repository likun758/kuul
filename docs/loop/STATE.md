# kuul 开发状态

> 循环的持久化状态：**Agent 会忘，仓库记得**。每一轮循环开工时先读这份文件，收工时更新它。
>
> 只记录无法从代码和 git 历史推出来的东西：进度、在途工作、已拍板的决策、待人决定的问题、踩过的坑。规则见 [LoopEngineering.md](LoopEngineering.md) §4。

**最后更新**：2026-12-02 · **当前阶段**：准备阶段与工程地基已合入 `main`（PR #4），即将启动 US-1

## 进度

| 阶段 | 状态 | 稳定点 | 备注 |
|---|---|---|---|
| 设计文档 | ✅ 完成 | `ae827fb` | `docs/init/` 五份文档 |
| Maven 骨架 | ✅ 完成 | PR [#1](https://github.com/likun758/kuul/pull/1) 已合并 | 10 个模块，能编译、测试、打包；CI 覆盖 JDK 21 / 25 |
| 项目官网 | ✅ 完成 | PR [#2](https://github.com/likun758/kuul/pull/2)、[#3](https://github.com/likun758/kuul/pull/3) 已合并 | 部署到 GitHub Pages |
| 循环工程 | ✅ 完成 | PR #3 已合并 | 本目录、`scripts/verify.sh`、`.claude/agents/`、`.claude/skills/` |
| 准备阶段 | ✅ 完成 | PR [#4](https://github.com/likun758/kuul/pull/4) 已合并 | 宪章 v1.1.0、`specs/001-core-runtime/` 全套产物（含 `tasks.md`）；`/speckit-analyze` 的 CRITICAL 与三项决策已处理 |
| 工程地基 | ✅ 完成 | PR #4 已合并 | `/kuul-init`：JSON 日志（T007）、`.editorconfig`、Spotless（AOSP）、PMD 7 编码规约、SpotBugs + Find Security Bugs、`-Psecurity` 依赖扫描、`security.yml`、pre-commit |
| US-1 对接 LLM | ⏳ 未开始 | tag `us-1` | 依赖：准备阶段 |
| US-2 ReAct + 治理骨架 | ⏳ 未开始 | tag `us-2` | Demo 1 |
| US-3 Memory | ⏳ 未开始 | tag `us-3` | Demo 2，可与 US-4 并行 |
| US-4 Tool + 沙箱 | ⏳ 未开始 | tag `us-4` | Demo 3，可与 US-3 并行 |
| US-5 Web + 收口 | ⏳ 未开始 | tag `us-5` | Demo 4、Demo 5 |

## 在途工作

- 分支 `001-core-runtime-us1`（从 `main` 拉出）：`/speckit-analyze` 余下的机械修正已改进 `tasks.md` / plan / contracts / spec / 技术方案（D2、C1–C5、I3、A1、A3、U1、E1–E5、F1、B1；新增 T002a、T136a，共 141 个 task），待提交；之后在本分支推进 US-1。

## 下一步

1. 提交 analyze 修正（等用户同意）。
2. 启动 US-1 的 Story 循环（`/story-loop US-1`）。
3. 在仓库 Secret 里配置 `NVD_API_KEY`（PR #4 上的 "Dependency CVE scan" 显示 pass，实际因缺 Secret 跳过了扫描）。

## 已拍板的决策

| 日期 | 决策 | 原因 |
|---|---|---|
| 2026-11-23 | `kuul.jar` 保持约 125 MB，暂不瘦身 | 体积主要来自 `openai-java-core`；只影响分发和启动，不影响功能 |
| 2026-11-23 | `kuul-cli` 单独 shade 出 `-exec.jar`，只含轻命令 | 不启动 Spring 也能查版本、看帮助 |
| 2026-11-23 | 官网用 VitePress，中文在根路径、英文在 `/en/` | 两边页面一一对应，便于同步检查 |
| 2026-11-23 | 英文页面的架构图单独翻译，放在 `site/public/images/en/` | 中文原图保持不变 |
| 2026-12-01 | 宪章修订到 v1.1.0：C4 改为"只调 `ChatModel.call`、不用 `ChatClient`、只传 `DefinitionOnlyToolCallback`"，`verify.sh` 的 C4 守卫同步改为 4 条 | Spring AI 2.0.3 已删除 `internalToolExecutionEnabled`，`ChatModel` 本身不再执行 Tool（research R1） |
| 2026-12-01 | 长期记忆按 (Profile, 用户) 隔离：`memory/<profile>/<user>/MEMORY.md`；用户 ID 字符白名单，不合法直接拒绝 | 多 Agent、多用户并存时避免记忆串扰；用户 ID 拼路径要防穿越 |
| 2026-12-01 | REST 信任调用方传入的 `userId`；审计同时记 `actor`（Key）和 `user_id` | API Key 代表受信的集成系统；按 Key 限制用户属于扩展阶段 RBAC |
| 2026-12-01 | HTTPS：内置 TLS 可选开启 + 文档给反向代理示例 | 单进程"装好就跑"，又不强迫部署 Nginx |
| 2026-12-01 | 性能指标 US-5 必须压测出报告，未达标不阻塞发布 | 与需求分析 §6 一致；5 个 Demo 仍是硬条件 |
| 2026-12-01 | MCP SDK 升级到 2.2.0，以 2026-07-28 为基线；`McpClientService` 内含新、旧两套客户端，`protocol: auto` 自动回退 | 2.2.0 的 `modern` 客户端支持 2026-07-28，但不兼容旧版 Server；现存 Server 多为旧版。在 Boot 锁定的 reactor 3.8.9 下重编译 SDK 源码通过（research R2） |
| 2026-12-02 | US-1 增加 Demo 0（`Demo0ProviderE2ETest`，按名称对接模型的 E2E） | 宪章 VIII 要求每个 Story 有 Demo 和 E2E，不改宪章 |
| 2026-12-02 | 真实 Key 冒烟：DeepSeek 和 Kimi 都必须通过才能打 tag `us-1`（不进 CI） | spec FR-002 要求两个都跑通 |
| 2026-12-02 | 核心阶段只支持 `openai-compatible`，`anthropic` 移到扩展阶段 | DeepSeek、Kimi、本地服务都走 OpenAI 兼容协议，核心阶段不需要第二套适配 |
| 2026-12-02 | 除 `/health` 外每次 API 请求都写 `api_access` 审计（成功、失败、被拒都记） | spec FR-031"接口访问"按字面执行；`/health` 是探活，记了只会刷屏 |
| 2026-12-02 | 格式用 google-java-format 的 AOSP 风格（4 空格），Spotless 在 `verify` 中检查 | 与现有代码一致，接入时只改了 13 个文件的换行 |
| 2026-12-02 | 阿里编码规约用 PMD 7.30 内置规则落地（`config/pmd/kuul-ruleset.xml`，逐条标注手册章节），不用 p3c-pmd | p3c-pmd 2.1.1 基于 PMD 6，读不了 JDK 21 的 class 文件，会静默跳过文件且构建仍绿 |
| 2026-12-02 | 规约规则只查 `src/main`；`AvoidCatchingGenericException` 不禁 `Exception` | 测试代码的 `throws Exception` 是惯用法；`ToolExecutor` / ReAct 循环必须把一切异常转成 `ToolResult` |
| 2026-12-02 | 规约加禁 `synchronized`（方法级和语句级） | 执行模型是虚拟线程（D4），JDK 21 上 `synchronized` 会钉住载体线程；用 `ReentrantLock` |
| 2026-12-02 | SpotBugs + Find Security Bugs 进 `verify`（effort Max、threshold Medium）；OWASP Dependency-Check 放 `-Psecurity`，CVSS ≥ 7 失败，CI 每周 + 改 POM 的 PR 跑 | 依赖扫描要同步 NVD，太慢，不适合每次构建 |
| 2026-12-02 | 历史截断只在 `MemoryService.context` 做，`PromptBuilder` 只组装；HTTP 重定向每一跳调 `SandboxChecker.checkRedirect`；新增 `agent.tool_timeout`（默认 30 秒）；重试退避 200 ms × 2ⁿ | `/speckit-analyze` I3、D2、A3、B1：避免两处截断，治理逻辑不进 Tool，Tool 统一有超时 |
| 2026-12-02 | 应用日志默认 JSON（logstash 格式，控制台 + `.kuul/logs/app/`），`dev` profile 保留可读格式 | Boot 4 自带结构化日志，不引入 logstash-logback-encoder |

## 待人决定


- 架构图是白底，暗色模式下不协调。是否要做暗色版本？
- 是否给仓库开启分支保护（要求 CI 通过才能合并）？
- 是否把 `scripts/verify.sh --fast` 加进 `ci.yml`，让宪章守卫也在 CI 上把关？
- 仓库 Secret `NVD_API_KEY` 由谁申请、配置？未配置时 `security.yml` 会告警并跳过扫描（不算通过）。

## 踩过的坑

只记会再犯的，修完的 bug 本身看 git 历史。

- **本机没有系统 Java**：构建前设置 `JAVA_HOME=~/Tools/Language/JVM/jdk-21.0.8.jdk/Contents/Home`，并用 `./mvnw`。
- **Boot 4 / Spring AI 2.x 的 API 和训练数据不同**：先查官方文档再写；编译报错往往说明用了旧 API。
- **MCP SDK 2.2.0 有两套 API**：`io.modelcontextprotocol.client`（旧版，最高 2025-11-25）和 `io.modelcontextprotocol.modern.client`（2026-07-28）。只看 `ProtocolVersions` 会误判 SDK 不支持新规范。
- **核对 API 最可靠的办法是读本机 Maven 仓库里的 jar / sources jar**（`javap`、解压源码）。例：Spring AI 2.0.3 已没有 `internalToolExecutionEnabled`；全项目是 Jackson 3（`tools.jackson.*`）。
- **parent POM 已经绑定了 `repackage`**：子模块再声明一次会执行两遍。
- **CSS 优先级**：入场动画的 `.motion .reveal.in` 盖掉了 `.card:hover`。悬停、动画这类问题只有在浏览器里实际操作才能发现，构建通过不代表效果正确。
- **浏览器预览**：窗格隐藏时截图会失败；滚动后立刻截图可能是空白，需要稍等。
- **英文 SVG 比中文长**：翻译后要量一下文字是否超出方框（`verify.sh` 不查这一项，要在浏览器里检查）。
- **PR 合并后**：原分支不要再复用，从最新的 `main` 拉新分支。
- **静态检查"绿"不等于检查过**：PMD 6 遇到 JDK 21 class 文件只打警告、跳过文件，构建照样成功。接新检查工具时必须用会失败的探针证明它真的在查，并开 `skipPmdError=false` 这类开关。
- **比较 jar 体积要先 `clean`**：`target/` 里的旧 jar 会让体积对比失真，基线要在干净的 worktree 里重新构建。
- **`kuul chat` 与 JSON 控制台日志会混在 stdout**：默认控制台日志是 JSON，US-2 实现 `chat` 时要让对话模式的日志只写文件（或只写 stderr），否则回复里会夹着日志行。
