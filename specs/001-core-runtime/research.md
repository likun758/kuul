# Research: kuul 核心阶段运行时

**Feature**: [spec.md](spec.md) · **Plan**: [plan.md](plan.md) · **Date**: 2026-12-01

技术选型大部分已在 `docs/init/TechnicalSolution.md` §1 决议，这里不重复论证。本文只记录两类内容：

1. 规划时**对本地依赖做了实际核对**的结论（版本、API 是否存在）；
2. spec 澄清引入、技术方案尚未覆盖的设计决议。

核对方式：直接读本机 Maven 仓库中的 jar 和 sources jar（`javap` + 源码），不凭记忆。

---

## R1. Spring AI 2.0.3 已没有 `internalToolExecutionEnabled`（已修订宪章 IV / C4）

- **核对结果**：
  - `OpenAiChatOptions`、`OpenAiChatOptions.AbstractBuilder`、`ToolCallingChatOptions`、`DefaultToolCallingChatOptions`
    中都**不存在** `internalToolExecutionEnabled` 的 getter / setter / builder 方法。
  - `OpenAiChatModel.call()` → `internalCall()` 中只调用 `toolCallingManager.resolveToolDefinitions(...)`，
    把 Tool 定义放进请求；**从不调用 `executeToolCalls`**。模型返回的 `tool_calls` 原样放在 `AssistantMessage` 里交还给调用方。
  - 2.x 中 Tool 的自动执行只发生在 `ChatClient` 一侧（advisor 链），kuul 不使用 `ChatClient`。
- **Decision**：C4 的**意图**（Spring AI 绝不执行 Tool，执行权只属于 `ToolExecutor`）在 2.0.3 上用以下三条落实：
  1. `kuul-provider` 只直接调用 `ChatModel.call(Prompt)`，**禁止使用 `ChatClient`**（及其 Tool advisor）；
  2. 传给 Spring AI 的 Tool 只是"仅定义"的 `ToolCallback`（`DefinitionOnlyToolCallback`）：`getToolDefinition()` 返回 Schema，
     `call(...)` 一律抛 `IllegalStateException("kuul: tool execution belongs to ToolExecutor")`；
  3. 契约测试：WireMock 返回带 `tool_calls` 的响应，断言 `ProviderService` 返回结构化的 Tool 调用列表、且没有任何 `ToolCallback.call` 被触发。
- **已决定（2026-12-01，用户授权）**：宪章 IV 修订为 v1.1.0，按上面三条写成规则；同步修改 `CLAUDE.md` C4、技术方案 D2、
  AI 编程指南、LoopEngineering、`kuul-reviewer` 和官网。`verify.sh` 的 C4 守卫改为四条：禁止 `ChatClient`；禁止 `executeToolCalls` /
  `internalToolExecutionEnabled`；`kuul-provider` 禁止出现可执行回调（`MethodToolCallback` 等）；`kuul-provider` 一旦传 `toolCallbacks(...)`
  就必须定义 `DefinitionOnlyToolCallback`。
- **Alternatives considered**：
  - 降级到 Spring AI 1.x 以保留该开关——违反宪章 I（版本线），否决；
  - 自定义一个 no-op `ToolCallingManager` 注入 `OpenAiChatModel.builder().toolCallingManager(...)`——可作为第四道保险，
    但 `ChatModel` 本身已不执行，收益有限；保留为可选项。

## R2. MCP Java SDK 升级到 2.2.0，以 2026-07-28 为基线

- **核对结果**（2026-12-01，Maven Central + sources jar）：
  - 最新正式版为 2.2.0（2026-11-16 发布）。它包含两套 API：
    - 旧客户端 `io.modelcontextprotocol.client`：基于 `initialize` 握手，`ProtocolVersions` 最高 `2025-11-25`；
      API 为 `McpClient.sync(transport)`、`McpSyncClient.initialize() / listTools(cursor) / callTool(...)`，
      传输为 `StdioClientTransport`、`HttpClientStreamableHttpTransport`；
    - 新客户端 `io.modelcontextprotocol.modern.client`：`McpSchema.LATEST_PROTOCOL_VERSION = "2026-07-28"`，无握手、无状态，
      传输为 `StdioMcpClientTransport`、`HttpClientMcpTransport`。javadoc 写明"Builds clients for MCP 2026-07-28 servers"。
  - 两套客户端**不会自动回退**；SDK 把"同一端点支持两个版本"排在 2.3.0 里程碑（java-sdk issue #1203，未发布）。
  - 依赖兼容：2.2.0 声明 reactor-core 3.9.0-RC1，但 Boot 4.0.10 锁定 reactor 3.8.9。用 kuul-tool 的实际 classpath
    （reactor 3.8.9、Jackson 3.1.8、jackson-annotations 2.21）重新编译 2.2.0 全部非 servlet 源码（198 个文件），**编译通过**，
    没有用到 3.9 才有的 API。servlet 服务端传输是可选依赖，kuul 用不到。`./mvnw verify` 通过。
- **Decision**：
  - 升级到 MCP SDK 2.2.0（根 `pom.xml` 的 `mcp-sdk.version`）；基线为 2026-07-28 版规范。
  - `McpClientService` 内部按 Server 选择客户端：`mcp_servers.yaml` 的 `protocol` 取 `auto`（默认）、`2026-07-28` 或 `2025-11-25`。
    `auto` 先用新客户端发请求，Server 返回不支持的协议版本（`UnsupportedProtocolVersion`）或旧版错误时，退回旧客户端，并把结果缓存到下次重连。
    回退的具体判定在 US-4 用两个测试 Server（新、旧各一个）验证后定稿。
  - 两套客户端的差异只留在 `McpClientService` 内部，对外仍是 `KuulTool`。
- **Alternatives considered**：
  - 停在 2.1.0、把基线改成 2025-11-25：做不到 2026-07-28，否决；
  - 只用新客户端：现存的 MCP Server（如 `@modelcontextprotocol/server-github`）大多还在旧版协议上，Demo 3 会受影响，否决；
  - 等 2.3.0：时间不确定，且 US-4 可以先用 `auto` 回退满足需求。

## R3. JSON 生态统一在 Jackson 3

- **核对结果**：Spring Boot 4.0.10 使用 Jackson 3（`tools.jackson.core:jackson-databind` 3.1.8）；
  `com.networknt:json-schema-validator` 3.0.8（随 MCP SDK 2.2.0 传递引入）依赖 `tools.jackson.*`；MCP SDK 走 `mcp-json-jackson3`。
- **Decision**：全项目只用 Jackson 3（`tools.jackson.*`）。YAML 用 `jackson-dataformat-yaml`（Jackson 3），
  Profile / `kuul.yaml` / `mcp_servers.yaml` 的 Schema 校验用 networknt json-schema-validator 3.0.8（JSON Schema 2020-12，与 MCP SDK 共用同一版本）。
  `kuul-core` 只依赖 `jackson-databind`（Tool 参数是 `JsonNode`），不依赖 Spring。
- **Alternatives considered**：Jackson 2（`com.fasterxml`）——会和 Boot 4、MCP SDK 产生两套 ObjectMapper，否决。

## R4. Flyway 11.14.1 + SQLite：编程式迁移，不用 Boot 自动配置

- **核对结果**：`flyway-core` 11.14.1 内置 `org.flywaydb.core.internal.database.sqlite`，不需要额外的 database 模块；
  sqlite-jdbc 为 3.50.3.0。
- **Decision**：`kuul-storage` 提供 `KuulDatabase.open(Path dbFile)`：创建 `SQLiteDataSource`（`journal_mode=WAL`、`busy_timeout=5000`、
  `foreign_keys=ON`），随后 `Flyway.configure().dataSource(ds).locations("classpath:db/migration").load().migrate()`。
  轻命令（`init`、`session list`、`audit tail` 中读库部分）和 Spring 上下文复用同一个入口。
  不使用 Boot 的 Flyway / DataSource 自动配置，避免轻命令必须启动 Spring。
- **写入**：所有写操作提交到 `SqliteWriteExecutor`（单线程 `ExecutorService`），返回 `CompletableFuture`；调用方同步 `join()`。
  读操作直接用 `JdbcClient` 并发执行。
- **Alternatives considered**：H2（技术方案 §1.3 已否决）；Boot 自动配置 Flyway（轻命令拿不到）。

## R5. 长期记忆按 (Profile, 用户) 隔离的落盘布局（spec 澄清 Q1）

- **Decision**：路径为 `.kuul/memory/<profile>/<userKey>/MEMORY.md`。
  - `userKey` 由用户 ID 规范化得到：允许 `[A-Za-z0-9._@-]`，长度 1–64，且不能是 `.` 或 `..`；不合法的用户 ID 在入口处
    （REST 400 / CLI 报错）拒绝，**不做转义**，避免两个不同 ID 映射到同一目录。
  - 目录名 `userKey` 必须在大小写不敏感的文件系统（macOS、Windows 默认）上也不冲突：用户 ID 不含大写字母时
    `userKey` 就是用户 ID 本身；含大写字母时为"小写后的 ID + `~` + 原 ID 的 SHA-256 前 8 位十六进制"（如 `Alice` →
    `alice~3bc51062`）。`~` 不在用户 ID 字符集内，所以不会与任何真实 ID 撞名（US-3 审查发现，2026-12-04 补充）。
  - 路径拼接后同样 `normalize` 并校验仍在 `.kuul/memory/` 之下（与文件沙箱相同的防穿越逻辑）。
  - CLI 的用户 ID 取 `System.getProperty("user.name")`；REST 取请求体 `userId`，缺省时取 API Key 标识（`key-<前 8 位哈希>`）。
- **Rationale**：调用方传入的用户 ID 是不可信输入（spec 澄清 Q4 只信任其"身份声明"，不信任其字符内容），直接拼路径会导致目录穿越。
- **已同步文档**：技术方案 §5（`MEMORY.md` 路径）、§9.1（工作区目录树）、§7（`GET /memory` 参数）（2026-12-01）。

## R6. 内置 HTTPS（spec 澄清 Q3）

- **Decision**：使用 Spring Boot SSL bundle（PEM 或 JKS / PKCS12），在 `kuul.yaml` 的 `server.tls` 段配置：
  `enabled`、`cert` / `key`（PEM）或 `keystore` + `keystore_password: ${KUUL_TLS_KEYSTORE_PASSWORD}`。
  `ConfigLoader` 把它映射为 `server.ssl.bundle` + `spring.ssl.bundle.*` 属性传给 Spring 上下文；口令遵循密钥外置规则（不允许明文）。
  未配置时只监听 HTTP。证书文件不存在或口令缺失时启动失败并给出文件 + 字段路径。
- **文档**：快速开始给出 Nginx 终止 TLS 的反向代理示例，并提示明文 HTTP 下 API Key 可被窃听。
- **已同步文档**：技术方案 §7（2026-12-01）。

## R7. 审计中的终端用户 ID（spec 澄清 Q4）

- **Decision**：`AuditEvent` 增加 `user_id` 字段；`actor` 仍记录操作者（CLI 为 OS 用户、REST 为 API Key 标识）。
  REST 调用方传入的 `userId` 原样（经长度截断）记入 `user_id`。
- **已同步文档**：技术方案 §8 `AuditEvent` 字段表（2026-12-01）。

## R8. ToolExecutor 六步管线的规范顺序

- **Decision**：以技术方案图 10 为准：**a 查找**（`ToolRegistry`，不存在 → `not_found`）→ **b 授权**（`PolicyGuard`，未授权 → `denied`）→
  **c 校验**（JSON Schema 参数校验 + `SandboxChecker`）→ **d 执行**（超时、输出上限、可重试错误指数退避 ≤ 3 次）→
  **e 记录**（`tool_invocations` + 审计事件，参数脱敏）→ **f 回填**（`ToolResult` 包裹分隔标记后作为 tool 消息入历史）。
  a–d 任一步失败都直接跳到 e，**e、f 对每一次调用都必然执行**。
- spec FR-030 的措辞已按此顺序对齐。扩展点：人工审批 `ApprovalGate` 将来插在 b 与 d 之间（技术方案 §13.3）。

## R9. 测试工具

- **Decision**：JUnit 5 + AssertJ（父 POM 已有）；WireMock 3.x standalone（`org.wiremock:wiremock-standalone`，测试作用域）模拟
  OpenAI 兼容接口和外部 HTTP；`ScriptedProvider`（`kuul-core` 测试夹具，实现 `ProviderService`，按脚本依次返回响应）覆盖 ReAct 分支；
  本地 stdio MCP 测试 Server 用 MCP SDK 的 server 端 API 写成一个独立 main 类，测试时以子进程启动。
  E2E 测试放在 `kuul-boot/src/test/java/io/kuul/e2e/`，每个 Demo 一个类。
- **版本核对**：WireMock 的具体版本在 US-1 开工时用 `./mvnw dependency:tree` 确认与 Jetty 12 / Boot 4 兼容后再锁定。

## R10. 压测（spec 澄清 Q2）

- **Decision**：US-5 用 JDK `HttpClient` + 虚拟线程写一个压测 harness（`kuul-boot` 测试源码中的 `LoadTestMain`，不进 CI），
  Provider 换成固定 50 ms 延迟的 `ScriptedProvider`，测量：会话创建 P99、内部转发开销（端到端耗时减去模拟模型耗时）、
  100 并发会话、10 个 Profile 连续 4 小时。结果写入 `specs/001-core-runtime/perf-report.md`；未达标项记为已知问题，不阻塞发布。
