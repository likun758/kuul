# kuul Constitution

kuul 是 Java 原生、私有部署、可审计的企业级 Agent OS：一个 Spring Boot 单体应用，打包成单个 fat JAR。
业务方只做两件事：写 YAML Profile 配置 Agent，用 MCP 写 Tool。本宪章是开发 kuul 时不可协商的原则，
来源为 `docs/init/AIProgrammingGuide.md` §3.2、`docs/init/RequirementAnalysis.md` §1 与 §3.6、
`docs/init/TechnicalSolution.md` §1.2（D1–D9）。

## Core Principles

### I. 技术基线与交付形态（C1）

- 运行时必须是 JDK 21+（推荐 25 LTS），使用虚拟线程；应用框架必须是 Spring Boot 4.0.x；
  LLM 接入必须是 Spring AI 2.x。禁止退回 Spring Boot 3 / Spring AI 1.x 的 API。
- 工程必须是 10 个 Maven 模块：`kuul-core`、`kuul-provider`、`kuul-memory`、`kuul-tool`、
  `kuul-governance`、`kuul-storage`、`kuul-web`、`kuul-channel`、`kuul-cli`、`kuul-boot`。
  新增或合并模块属于宪章修订。
- 交付物必须是单个 fat JAR（`kuul-boot/target/kuul.jar`）。CLI 命令分轻、重两类，轻命令不启动 Spring（D9）。
- 执行模型是同步阻塞 + 虚拟线程，禁止引入响应式编程栈（D4）。

**理由**：AI 的训练数据以旧版本线为主，最容易写回旧 API；"装好就跑"是私有部署的前提。

### II. 范围纪律（C2）

- 核心阶段只做五大能力（对接 LLM、ReAct 循环、Memory、Tool 体系、Web Service）加治理基线
  （Tool Policy、审计、API Key 鉴权、密钥外置）。
- 禁止在核心阶段实现扩展功能：多租户、SSO/RBAC、人工审批、IM 渠道、流式输出、并行 Tool、
  子 Agent、Provider 容灾、向量检索、Kubernetes 等。只允许保留 `TechnicalSolution.md` §13.3 列出的扩展点
  （如 `tenant_id` 字段固定为 `default`、`AuditSink` 接口），扩展点不得带有实际扩展逻辑。
- 永远不做：可视化编排、Agent 编程框架、模型本身、SaaS 优先形态、不受审批约束的自我进化。

**理由**：AI 倾向于"顺手"实现相邻功能，范围膨胀会拖垮可验收的核心阶段。

### III. 自研引擎与依赖方向（C3）

- ReAct 循环必须由 kuul 自己实现（`ReActLoop`、`PromptBuilder`、`ToolExecutor`、`ContextLoader`），
  禁止使用任何框架提供的 Agent 抽象（D1）。
- `kuul-core` 禁止依赖 Spring AI：不得出现 `org.springframework.ai` 的 import 或 Maven 依赖。
  Spring AI 只能出现在 `kuul-provider` 和 `kuul-tool`。
- 引擎通过 kuul 自己的接口（`ProviderService`、`KuulTool`、`AuditSink`、`MemoryService`）与外部交互，
  Spring AI 的类型不得渗透进 `kuul-core`。

**理由**：引擎可控、依赖方向正确，以后可以替换 Provider 实现而不动引擎。

### IV. Spring AI 只用一半（C4）

- Spring AI 只允许用于 Provider 协议适配（`ChatModel`）和 `@Tool` 的 JSON Schema 生成。
- Tool 的执行权只属于 kuul 的 `ToolExecutor`，禁止 Spring AI 或任何其他组件直接执行 Tool。
  基线为 Spring AI 2.0.3：`ChatModel.call(Prompt)` 只把 Tool 定义放进请求、把 `tool_calls` 原样交回，
  不再提供 `internalToolExecutionEnabled` 开关。据此必须做到：
  - 只直接调用 `ChatModel.call(Prompt)`；禁止使用 `ChatClient` 及其 Tool advisor，禁止调用 `ToolCallingManager.executeToolCalls`；
  - `kuul-provider` 传给 Spring AI 的 Tool 只能是"仅定义"的 `DefinitionOnlyToolCallback`：只提供 `ToolDefinition`，
    `call(...)` 一律抛异常；禁止把可执行的 `MethodToolCallback` / `FunctionToolCallback` 交给 `ChatModel`；
  - `kuul-tool` 中由 `@Tool` 生成的可执行回调只能包装成 `KuulTool`，经 `ToolExecutor` 调用；
  - 契约测试必须断言：模型返回 `tool_calls` 时，没有任何 `ToolCallback.call` 被触发。
- 升级 Spring AI 版本时，必须重新核对它是否在 `ChatModel` 内部执行 Tool，并在需要时修订本条。

**理由**：这是 AI 最容易写错的一条。让 Spring AI 执行 Tool 会导致 Tool 被执行两次，并绕过策略和审计（D2）。
AI 的训练数据多为 1.x 的 `internalToolExecutionEnabled` 写法，在 2.0.3 上会编译失败。

### V. 治理不可绕过（C5）

- 所有 Tool（内置 Tool、`@Tool` Bean、MCP Tool、`save_memory` / `recall_memory`）都必须包装为 `KuulTool`，
  并且只能经由 `ToolExecutor` 六步管线执行（D5、D6）。禁止为任何 Tool 开捷径。
- Tool Policy 默认拒绝：Profile 的 `tools` 列表就是 allow-list，未声明即拒绝；被拒绝的调用必须回传原因并记入审计。
- 高风险 Tool（`shell`、`write_file`、`http_post`）禁止通过通配符授权，必须在 Profile 中单独列出。
- 每一次模型调用和 Tool 调用都必须审计：写入 JSONL 审计流水，并落库到 `llm_calls` / `tool_invocations`。
  只写日志不算审计。审计内容必须先经 `Redactor` 脱敏再落盘。
- 密钥只能通过环境变量或独立密钥文件注入；Profile 中出现明文密钥时必须拒绝加载；缺失时报出
  "文件 + 字段路径 + 环境变量名"。
- 治理逻辑必须集中在 `ToolExecutor` 管线，禁止散落到各个 Tool 内部。

**理由**：治理优先是 kuul 区别于同类产品的地方，治理基线从核心阶段第一天就必须具备。

### VI. Provider 显式映射（C6）

- Provider 必须由 `ProviderRegistry` 按配置用代码创建，以"名称 → 实例"的显式映射管理。
- 禁止按 Bean 类型扫描或注入 Provider；禁止引入 Spring AI 的 starter 或自动配置，只能使用非 starter 模块
  （如 `spring-ai-openai`）。
- Provider 故障直接上报，核心阶段不做自动容灾。

**理由**：多个 Provider 并存时，按类型扫描会冲突，也无法从配置追溯到实例。

### VII. 存储边界（C7）

- 持久化必须是 SQLite（xerial sqlite-jdbc）+ Spring `JdbcClient` + Flyway 迁移脚本；长期记忆必须是 `MEMORY.md` 文件（D8）。
- 禁止 JPA / Hibernate，禁止 `ddl-auto` 或任何自动建表；表结构变更只能通过 Flyway 迁移。
- 禁止引入向量库或向量检索。
- SQLite 必须开启 WAL 模式，所有写操作必须走单线程写执行器。
- `MEMORY.md` 禁止缓存，每轮重新读取。

**理由**：单文件、零运维；SQLite 的 `ALTER TABLE` 能力弱，必须用迁移脚本管理。

### VIII. 测试先行与可演示（C8）

- 每个 task 必须先写失败的测试，再写实现。
- ReAct 循环的分支（终止、重试、拒绝、超时）必须用脚本化的模拟 Provider 确定性覆盖；LLM 和外部 HTTP 必须用 WireMock 模拟；
  MCP 链路必须用本地 stdio MCP 测试 Server 验证。自动化测试禁止调用真实模型。
- 每个 User Story 结束时必须有可演示的 Demo 和对应的 E2E 测试（`RequirementAnalysis.md` §6 的 5 个 Demo）。
- 禁止为了让测试变绿而放宽断言、删除测试或削弱守卫。
- 目标是跑通，而不是完美：不为未要求的场景做过度设计。

**理由**：每一步都必须可验证，否则 AI 生成的代码无法被信任。

## 架构与安全约束

- **模块职责**：Memory 不并入 Session，引擎只调用 `MemoryService.context(session)`；Tool 体系只在 `kuul-tool`
  一个模块中；SKILL.md 不是 Tool，是由 `ContextLoader` 加载的 prompt 输入，Skill 用到的 Tool 仍须在 Profile 中显式授权。
- **Prompt 注入顺序**：identity（默认 `SOUL.md`）→ `AGENTS.md` → `USER.md` → Skills → `MEMORY.md` → 对话历史。
- **Tool 输出不可信**：必须用固定分隔标记包裹后再回填给模型。Tool 抛出的异常不得逃出 ReAct 循环，一律转成 `ToolResult`。
- **沙箱加固**（应用层白名单，不用 SecurityManager，D7）：
  - Shell 必须用 `ProcessBuilder` 按参数数组执行，禁止经过 `bash -c`；必须拒绝 `;`、`|`、`&`、`$(`、反引号和重定向等元字符；
  - 文件路径必须先 `toRealPath` 再校验是否在允许的根目录内；
  - HTTP 必须手动跟随重定向，每一跳都重新校验域名白名单；
  - 所有 Tool 调用都受超时和资源上限约束。
- **Web 鉴权**：除 `/health` 外所有端点都必须要求 API Key，并使用常量时间比较。
- **合规**：kuul 不主动外发任何数据；审计覆盖所有模型调用和 Tool 调用。
- **非功能目标**：单节点 ≥ 10 个 Agent、≥ 100 个并发 Session；Session 创建 P99 < 200 ms；内部转发开销 < 50 ms（不含 LLM 耗时）。

## 开发流程与质量门禁

- **按 User Story 推进**：US-1 → US-2 →（US-3 ∥ US-4）→ US-5。Story 只描述依赖关系，不标优先级。
- **每个 Story 的固定流程**：开工前重读 `spec.md`、`plan.md`、`docs/loop/STATE.md` 和最近的代码 →
  `tasks` → `analyze` → `implement`（测试先行）→ 审查清单自查 → 再次 `analyze` → Demo 与 E2E → 由人决定提交并打 tag `us-N`。
- **任务颗粒度**：每个 task 改 1–2 个文件；每个 task 最多修 3 次，仍失败就停下来问人。
- **机器门禁**：每个 task 结束跑 `scripts/verify.sh --fast`（宪章守卫）；每个 Story 结束跑全量 `scripts/verify.sh`。
- **独立审查**：每个 Story 结束由 `kuul-reviewer` subagent 对照本宪章和 `CLAUDE.md` 审查清单独立审查，
  `BLOCK` 必须修复后重审。
- **设计漂移**：代码需要偏离 `docs/init/TechnicalSolution.md` 时，必须先改文档、经人同意，再改代码。
- **Boot 4 / Spring AI 2.x**：写 API 前先查官方文档；编译错误视为使用了旧 API 的信号。
- **人类闸门**：提交、打 tag、push、开 PR 都必须等用户明确同意。
- **增量阶段**（Bug 修复、新增 Tool / 端点）可以不走 Spec-Kit 全流程，但仍受本宪章全部原则约束。

## Governance

- 本宪章优先于其他所有开发实践和文档。文档之间冲突时，优先级为：本宪章 → `TechnicalSolution.md` → 其他设计文档 → 代码。
- **AI 禁止自行修改本宪章。** AI 认为某条原则有问题时，必须停止相关工作并告知用户，不得绕过。
- 修订流程：由人提出并讨论 → 同步修改 `docs/init/` 中的来源文档和 `CLAUDE.md` 的原则摘要 → 更新本文件和版本号 →
  在 `docs/loop/STATE.md` 的「已拍板的决策」中记录。
- 版本规则（语义化版本）：
  - MAJOR：删除原则或以不兼容方式重新定义原则；
  - MINOR：新增原则或章节，或实质性扩充约束；
  - PATCH：措辞澄清、错别字等非语义修改。
- 合规审查：每次提交前按 `CLAUDE.md`「提交前审查清单」逐项检查；`scripts/verify.sh` 对 C3–C7 做静态扫描；
  `kuul-reviewer` 对每个 Story 的 diff 做独立审查。任何违反都必须在合并前修复，不允许以"后续再改"豁免。
- 运行时开发指引见仓库根目录的 `CLAUDE.md`。

**Version**: 1.1.0 | **Ratified**: 2026-12-01 | **Last Amended**: 2026-12-01
