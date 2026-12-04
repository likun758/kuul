# kuul 开发状态

> 循环的持久化状态：**Agent 会忘，仓库记得**。每一轮循环开工时先读这份文件，收工时更新它。
>
> 只记录无法从代码和 git 历史推出来的东西：进度、在途工作、已拍板的决策、待人决定的问题、踩过的坑。规则见 [LoopEngineering.md](LoopEngineering.md) §4。

**最后更新**：2026-12-04 · **当前阶段**：US-2 代码完成、待提交；下一个是 US-3 ∥ US-4

## 进度

| 阶段 | 状态 | 稳定点 | 备注 |
|---|---|---|---|
| 设计文档 | ✅ 完成 | `ae827fb` | `docs/init/` 五份文档 |
| Maven 骨架 | ✅ 完成 | PR [#1](https://github.com/likun758/kuul/pull/1) 已合并 | 10 个模块，能编译、测试、打包；CI 覆盖 JDK 21 / 25 |
| 项目官网 | ✅ 完成 | PR [#2](https://github.com/likun758/kuul/pull/2)、[#3](https://github.com/likun758/kuul/pull/3) 已合并 | 部署到 GitHub Pages |
| 循环工程 | ✅ 完成 | PR #3 已合并 | 本目录、`scripts/verify.sh`、`.claude/agents/`、`.claude/skills/` |
| 准备阶段 | ✅ 完成 | PR [#4](https://github.com/likun758/kuul/pull/4) 已合并 | 宪章 v1.1.0、`specs/001-core-runtime/` 全套产物（含 `tasks.md`）；`/speckit-analyze` 的 CRITICAL 与三项决策已处理 |
| 工程地基 | ✅ 完成 | PR #4 已合并 | `/kuul-init`：JSON 日志（T007）、`.editorconfig`、Spotless（AOSP）、PMD 7 编码规约、SpotBugs + Find Security Bugs、`-Psecurity` 依赖扫描、`security.yml`、pre-commit |
| US-1 对接 LLM | ✅ 完成 | tag `us-1`，PR [#5](https://github.com/likun758/kuul/pull/5) 已合并 | T001–T038a 完成；契约测试 + Demo 0 E2E 绿；DeepSeek 真实冒烟通过；Kimi 暂以 WireMock 模拟（Demo 0），真实冒烟待补 |
| US-2 ReAct + 治理骨架 | ✅ 完成（待提交） | 分支 `001-core-runtime-us2`（未提交） | T039–T070 完成；Demo 1 E2E 绿；Demo 1 用真实 DeepSeek + wttr.in 跑通（正、负两例）；审查 PASS |
| US-3 Memory | ⏳ 未开始 | tag `us-3` | Demo 2，可与 US-4 并行 |
| US-4 Tool + 沙箱 | ⏳ 未开始 | tag `us-4` | Demo 3，可与 US-3 并行 |
| US-5 Web + 收口 | ⏳ 未开始 | tag `us-5` | Demo 4、Demo 5 |

## 在途工作

- 分支 `001-core-runtime-us2`：US-2 全部代码未提交，等用户同意后提交、打 tag `us-2`。
- Kimi 真实冒烟待补（有 `MOONSHOT_API_KEY` 时跑 `./mvnw -pl kuul-provider -am verify -Psmoke`）。默认模型 `kimi-k2-turbo-preview`、地址 `https://api.moonshot.cn/v1`，可用 `MOONSHOT_MODEL` / `MOONSHOT_BASE_URL` 覆盖。
- 官网的「初始化工作区」「对话」两节仍标「设计目标」，`kuul init` / `kuul chat` 已可用，需用 `/site-loop` 改为「可用」（中英同步）。
- 审查留给后续 Story 的非阻塞项（US-1、US-2 审查）：
  - US-4：`mcp_servers.yaml` 的 `headers.Authorization` 考虑列为敏感键；
  - US-4：`@KuulRisk` 缺省为 LOW——通配符授权上线时，`shell` / `write_file` / `http_post` 要按名称固定为 HIGH，并加断言每个内置 Tool 风险等级的测试；
  - US-4：`SandboxCheckerImpl` 对未在映射里的内置 Tool 默认放行，加新内置 Tool 时要么加映射、要么默认拒绝；
  - US-4：`write_file` 检查与写入之间的符号链接替换（TOCTOU），shell 上线后写入前重新解析或用 `NOFOLLOW_LINKS`；
  - US-4：`verify.sh` 的"只有 ToolExecutor 执行 Tool"守卫只扫提到 `KuulTool` / `ToolRegistry` 的文件，直接调 `@Tool` 方法的代码查不到；
  - US-5：`SessionLocks` 不清理条目，`serve` 长跑时随会话数增长；
  - US-5：`tool_invocations` / `llm_calls` / 会话仍在内存，换 SQLite。

## 下一步

1. 提交 US-2、打 tag `us-2`、推送 / 开 PR（等用户同意）。
2. 启动 US-3 或 US-4（`/story-loop US-3`、`/story-loop US-4`，可并行）。
3. 有 `MOONSHOT_API_KEY` 时补跑 Kimi 真实冒烟。
4. 在仓库 Secret 里配置 `NVD_API_KEY`（PR #4 上的 "Dependency CVE scan" 显示 pass，实际因缺 Secret 跳过了扫描）。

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
| 2026-12-03 | Kimi 暂以 WireMock 模拟（Demo 0 中的 `kimi` Provider）代替真实冒烟，不阻塞 US-1；拿到 Key 后补跑 | 用户决定；两者同为 OpenAI 兼容协议，DeepSeek 真实冒烟已通过 |
| 2026-12-03 | 接受 `kuul-cli` 的 `-exec.jar` 含 Spring JDBC 类（约 25MB）：轻命令不启动 Spring 上下文即可 | 用户决定；T006 让轻命令经 `kuul-storage` 读 SQLite，不再另写一套纯 JDBC |
| 2026-12-02 | 核心阶段只支持 `openai-compatible`，`anthropic` 移到扩展阶段 | DeepSeek、Kimi、本地服务都走 OpenAI 兼容协议，核心阶段不需要第二套适配 |
| 2026-12-02 | 除 `/health` 外每次 API 请求都写 `api_access` 审计（成功、失败、被拒都记） | spec FR-031"接口访问"按字面执行；`/health` 是探活，记了只会刷屏 |
| 2026-12-02 | 格式用 google-java-format 的 AOSP 风格（4 空格），Spotless 在 `verify` 中检查 | 与现有代码一致，接入时只改了 13 个文件的换行 |
| 2026-12-02 | 阿里编码规约用 PMD 7.30 内置规则落地（`config/pmd/kuul-ruleset.xml`，逐条标注手册章节），不用 p3c-pmd | p3c-pmd 2.1.1 基于 PMD 6，读不了 JDK 21 的 class 文件，会静默跳过文件且构建仍绿 |
| 2026-12-02 | 规约规则只查 `src/main`；`AvoidCatchingGenericException` 不禁 `Exception` | 测试代码的 `throws Exception` 是惯用法；`ToolExecutor` / ReAct 循环必须把一切异常转成 `ToolResult` |
| 2026-12-02 | 规约加禁 `synchronized`（方法级和语句级） | 执行模型是虚拟线程（D4），JDK 21 上 `synchronized` 会钉住载体线程；用 `ReentrantLock` |
| 2026-12-02 | SpotBugs + Find Security Bugs 进 `verify`（effort Max、threshold Medium）；OWASP Dependency-Check 放 `-Psecurity`，CVSS ≥ 7 失败，CI 每周 + 改 POM 的 PR 跑 | 依赖扫描要同步 NVD，太慢，不适合每次构建 |
| 2026-12-02 | 历史截断只在 `MemoryService.context` 做，`PromptBuilder` 只组装；HTTP 重定向每一跳调 `SandboxChecker.checkRedirect`；新增 `agent.tool_timeout`（默认 30 秒）；重试退避 200 ms × 2ⁿ | `/speckit-analyze` I3、D2、A3、B1：避免两处截断，治理逻辑不进 Tool，Tool 统一有超时 |
| 2026-12-02 | Provider 适配层 `maxRetries(0)`，新增可选 `providers.<name>.timeout`（默认 60 秒） | 隐式重试不会产生 `llm_calls` 记录，还会吃掉 60 秒截止时间；容灾属扩展阶段 |
| 2026-12-02 | 未配置 `api_key` 的 Provider 以 `""` 传给 Spring AI（no-auth） | 传 `null` 时 Spring AI 会读环境变量 `OPENAI_API_KEY` 并发给该 Provider 的 `base_url`（审查发现，测试中实际复现） |
| 2026-12-02 | `kuul-provider` 依赖 `kuul-governance`（用 `KuulConfig.ProviderConfig`、`ConfigException`） | governance 不依赖 provider，无环 |
| 2026-12-02 | `ProviderRequest` / `ToolContext` 携带 `CallContext`（trace、session、profile、actor、user） | `llm_calls`、`tool_invocations`、审计都要这五项 |
| 2026-12-02 | `SandboxPolicy` 中列表为 `null` 表示"未设置、继承"，空列表表示"一个都不允许" | Profile 只能收窄全局沙箱，两种语义必须区分 |
| 2026-12-02 | 应用日志默认 JSON（logstash 格式，控制台 + `.kuul/logs/app/`），`dev` profile 保留可读格式 | Boot 4 自带结构化日志，不引入 logstash-logback-encoder |
| 2026-12-04 | 沙箱与文件 Tool 的相对路径以 `.kuul/` 的上一级目录（项目目录）为基准；`.kuul/` 本身任何 Tool 都写不了 | quickstart 在项目目录运行 `kuul`；工作区里有配置、Profile 和审计，被 Tool 改写就能自我授权 |
| 2026-12-04 | `kuul.yaml` 缺 `sandbox.file` / `sandbox.http` 段 = 该类操作一律拒绝 | 默认拒绝；原 US-4 待办提前到 US-2 完成 |
| 2026-12-04 | Tool 执行受整体截止时间约束：每次尝试的超时取 min(`tool_timeout`, 剩余时间)，重试退避超过剩余时间就不再重试，时间用尽的调用不执行但仍记录并回复模型 | 否则一个不响应的 `http_get` 可把 60 秒截止时间拖到 80 秒以上（审查发现） |
| 2026-12-04 | `kuul chat` 走 `HeavyCommandRunner` SPI（`ServiceLoader`），`-exec.jar` 中提示需要 `kuul.jar`；对话模式关闭控制台日志（`logging.threshold.console=OFF`），JSON 日志只写 `logs/app/` | `kuul-cli` 不能依赖 `kuul-boot`；stdout 只放回复 |
| 2026-12-04 | 审计 JSONL 按事件的 UTC 日期分文件；`summary`、`actor` 再过一遍 Redactor（含自由文本中的 bearer / `sk-` / `key=value`） | 与 ISO-8601 UTC 时间戳一致；SDK 错误原文里可能带密钥（US-1 审查） |
| 2026-12-04 | Profile 不写 `channels` 时只开放 `cli`；写了就必须至少一项（`channels: []` 校验失败） | 用户决定；REST 暴露要显式声明 |
| 2026-12-04 | `PolicyGuardImpl` 只认精确名称，通配符在 US-4 之前一律不授权；`PromptBuilder` 只把已授权的 Tool 定义发给模型 | 默认拒绝；模型看不到未授权 Tool，真实模型通常不会尝试调用 |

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
- **Spring AI 2.0.3 的 OpenAI 模块会读环境变量**：`apiKey` 为 `null` 时用 `OPENAI_API_KEY`，`baseUrl` 为 `null` 时用 `OPENAI_BASE_URL`；带 Prompt 级 options 时不会合并模型默认 options（每次请求都要带 `model`）。`EmptyUsage` 返回 0 而不是 null。
- **宪章守卫按文本匹配**：注释里写 `ChatClient` 也会触发 C4 守卫，改措辞，不要放宽守卫。
- **kuul-core 测试需要真正的 SLF4J 实现**：只有 `slf4j-api` 时 MDC 是空实现，`trace_id` 测试会失败；已加 test 作用域的 logback。
- **本机 shell 导出了 `OPENAI_API_KEY`**：任何"无 Key"场景的测试都会被它污染，断言必须检查请求头真的没有带出去。
- **静态检查"绿"不等于检查过**：PMD 6 遇到 JDK 21 class 文件只打警告、跳过文件，构建照样成功。接新检查工具时必须用会失败的探针证明它真的在查，并开 `skipPmdError=false` 这类开关。
- **比较 jar 体积要先 `clean`**：`target/` 里的旧 jar 会让体积对比失真，基线要在干净的 worktree 里重新构建。
- **`kuul chat` 与 JSON 控制台日志会混在 stdout**：已用 `logging.threshold.console=OFF` 解决；以后新增的 CLI 重命令（`status`、`provider list` 等）同样要关掉控制台日志。
- **PMD `UnusedLocalVariable` 会抓 try-with-resources 里不用的变量**：锁、租约这类变量命名为 `ignored`。
- **`Files.exists` 默认跟随符号链接**：查"最深的已存在祖先"时要用 `LinkOption.NOFOLLOW_LINKS`，否则悬空链接会被当成不存在，写入时穿过链接落到沙箱外。
- **zsh 不按空格拆分变量**：`J="java -jar x"; $J` 会把整串当命令名；用函数代替。
