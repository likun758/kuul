# Implementation Plan: kuul 核心阶段运行时（五大能力 + 治理基线）

**Branch**: `001-core-runtime` | **Date**: 2026-12-01 | **Spec**: [spec.md](spec.md)

**Input**: Feature specification from `specs/001-core-runtime/spec.md`

**Note**: This template is filled in by the `/speckit-plan` command; its definition describes the execution workflow.

> [!NOTE]
> 规划中发现的三个问题已处理（2026-12-01）：
> 1. **宪章 IV / C4**：Spring AI 2.0.3 已删除 `internalToolExecutionEnabled`（[research.md](research.md) R1）。宪章已修订到 v1.1.0，
>    `CLAUDE.md`、技术方案 D2、`verify.sh` 的 C4 守卫同步更新。
> 2. **设计文档同步 spec 澄清**：技术方案 §5 / §7 / §8 / §9.1、需求分析 §3.3 和官网对应页面已按澄清 Q1、Q3、Q4 修改。
> 3. **MCP 基线**：升级到 MCP SDK 2.2.0，以 2026-07-28 为基线并兼容旧版 Server（[research.md](research.md) R2）。

## Summary

把 kuul 从"能编译的 10 模块骨架"做成可发布的核心阶段运行时：按名称接入 OpenAI 兼容模型（US-1）；自研 ReAct 循环，
所有 Tool 调用走 `ToolExecutor` 六步管线并默认拒绝、逐次审计（US-2）；按 (Profile, 用户) 隔离的 `MEMORY.md` 长期记忆（US-3）；
内置 Tool + MCP Client + Java 插件三类来源与加固沙箱（US-4）；10 个 REST 端点、API Key、可选 HTTPS、SQLite 持久化会话与调用记录、
13 个 CLI 命令（US-5）。技术方案沿用 `docs/init/TechnicalSolution.md`；本次规划对本地依赖做了实际核对，结论见 [research.md](research.md)。

## Technical Context

**Language/Version**: Java 21（CI 同时跑 21 / 25），虚拟线程；Maven Wrapper 3.9.16

**Primary Dependencies**: Spring Boot 4.0.10（`spring-boot-starter-webmvc`，Jackson 3）；Spring AI 2.0.3（仅 `spring-ai-openai`、`spring-ai-model`，非 starter）；
MCP Java SDK 2.2.0（`mcp` + `mcp-json-jackson3`；新、旧两套客户端，以 2026-07-28 为基线）；Picocli 4.7.7；networknt json-schema-validator 3.0.8；SLF4J + Logback（JSON 输出）

**Storage**: SQLite 3.50（xerial sqlite-jdbc，WAL + 单写线程）+ Spring `JdbcClient` + Flyway 11.14.1（编程式迁移）；
文件：Profile / Bootstrap / Skill / `MEMORY.md` / MCP 配置；审计：按天 JSONL

**Testing**: JUnit 5 + AssertJ；WireMock（模拟 OpenAI 兼容接口与外部 HTTP）；`ScriptedProvider`（ReAct 分支）；
本地 stdio MCP 测试 Server；每个 Demo 一个 E2E 测试；真实 Key 冒烟测试用 `-Psmoke` 单独执行

**Target Platform**: Linux（物理机 / 虚拟机 / Docker），macOS 用于开发；单个 fat JAR（`PropertiesLauncher`，`loader.path` 加载插件）

**Project Type**: 单体服务 + CLI（Spring Boot 应用，10 个 Maven 模块）

**Performance Goals**: ≥ 10 个 Agent、≥ 100 个并发会话；会话创建 P99 < 200 ms；内部开销 < 50 ms（不含 LLM）；10 Agent × 4 小时稳定
——US-5 必须压测出报告，未达标不阻塞发布（澄清 Q2）

**Constraints**: 单次 Agent 调用 ≤ 60 s；单条消息 ≤ 32KB；Shell 输出 ≤ 64KB；`MEMORY.md` 注入 ≤ 4000 字；kuul 不主动外发数据

**Scale/Scope**: 5 个 User Story、47+ 条功能需求、10 个 REST 端点、13 个 CLI 命令、8 个内置 Tool、3 张表

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| 原则 | 本计划如何满足 | Phase 0 前 | Phase 1 后 |
|---|---|---|---|
| I 技术基线（C1） | JDK 21+、Boot 4.0.10、Spring AI 2.0.3、10 模块不增减、单 fat JAR、同步 + 虚拟线程，无响应式栈 | ✅ | ✅ |
| II 范围纪律（C2） | 只做五大能力 + 治理基线；扩展点只留接口 / 字段：`tenant_id`、`AuditSink`、`RecallMode.SEMANTIC`、`provider.fallback`（忽略并告警） | ✅ | ✅ |
| III 自研引擎（C3） | `ReActLoop` 等在 `kuul-core`，只依赖 JDK + Jackson + SLF4J；Spring AI 只在 `kuul-provider`、`kuul-tool`（[core-spi](contracts/core-spi.md)） | ✅ | ✅ |
| IV Spring AI 只用一半（C4） | 按宪章 v1.1.0：只调 `ChatModel.call`、不用 `ChatClient`；只传 `DefinitionOnlyToolCallback`（`call` 抛异常）；契约测试断言无 Tool 被执行；`verify.sh` 4 条 C4 守卫 | ⚠️ | ✅（宪章已修订） |
| V 治理不可绕过（C5） | 唯一入口 `ToolExecutor`（a 查找 → b 授权 → c 校验 → d 执行 → e 记录 → f 回填），e/f 必执行；HIGH 风险 Tool 不被通配；JSONL + 表双落盘；`Redactor`；`${ENV}` / `${file:}` 密钥外置 | ✅ | ✅ |
| VI Provider 显式映射（C6） | `ProviderRegistry` 读 `kuul.yaml` 用 `OpenAiChatModel.builder()` 代码创建，`Map<String, ProviderService>`；不注入 `ChatModel` Bean；无 starter | ✅ | ✅ |
| VII 存储边界（C7） | SQLite + `JdbcClient` + Flyway；无 JPA、无 `ddl-auto`、无向量库；WAL + 单写线程；`MEMORY.md` 不缓存 | ✅ | ✅ |
| VIII 测试先行（C8） | 每个 task 先写失败测试；`ScriptedProvider` + WireMock + stdio MCP 测试 Server；每 Story 一个 Demo E2E；不调用真实模型 | ✅ | ✅ |
| 设计漂移规则 | 澄清 Q1 / Q3 / Q4 已同步到技术方案 §5、§7、§8、§9.1 和需求分析 §3.3 | ⚠️ | ✅ |

**结论**：全部通过。

## Project Structure

### Documentation (this feature)

```text
specs/001-core-runtime/
├── spec.md              # 功能规格（含澄清记录）
├── plan.md              # 本文件
├── research.md          # Phase 0：依赖核对与设计决议
├── data-model.md        # Phase 1：领域模型、文件、表、审计
├── quickstart.md        # Phase 1：每个 Story 的验证步骤
├── contracts/
│   ├── rest-api.md      # 10 个端点
│   ├── cli.md           # 13 个命令
│   ├── config-schemas.md# kuul.yaml / Profile / mcp_servers.yaml
│   └── core-spi.md      # kuul-core 模块间接口与不变量
├── checklists/requirements.md
└── tasks.md             # Phase 2（/speckit-tasks 生成，本命令不创建）
```

### Source Code (repository root)

沿用现有 10 模块骨架（包名 `io.kuul.<模块>`），只列出本特性新增的主要包。依赖方向：所有模块 → `kuul-core`；`kuul-boot` 组装全部。

```text
kuul-core/src/main/java/io/kuul/core/
├── model/        Message, ToolCall, ToolResult, ToolSpec, Profile, Session, AgentRequest/Response, StopReason
├── provider/     ProviderService, ProviderRegistry, ProviderRequest/Response, ProviderException
├── engine/       AgentService(Impl), ReActLoop, PromptBuilder, ContextLoader, ToolOutputFence
├── tool/         KuulTool, ToolRegistry, ToolExecutor, ToolContext, PolicyGuard, SandboxChecker (接口)
├── memory/       MemoryService, LongTermMemory, MemoryScope, RecallMode
├── session/      SessionStore, InMemorySessionStore (US-2 ~ US-4), SessionLocks
└── audit/        AuditEvent, AuditSink, LlmCallRecorder, ToolInvocationRecorder, InMemory 实现
kuul-core/src/test/java/io/kuul/core/testing/   ScriptedProvider, FakeTool（供其他模块测试复用：test-jar）

kuul-provider/   ProviderRegistryImpl, OpenAiCompatibleProvider, SpringAiMessageMapper, DefinitionOnlyToolCallback, RecordingProviderService
kuul-governance/ ConfigLoader, SecretResolver, ProfileLoader(+ JSON Schema), ProfileRegistry, PolicyGuardImpl, AuditService, JsonlAuditSink, Redactor
kuul-tool/       builtin/{FileTools, ShellTool, HttpTools}, SandboxCheckerImpl, ToolRegistryImpl, mcp/McpClientService, plugin/PluginToolScanner
                 src/test/java/io/kuul/tool/mcp/testserver/  新、旧两套 stdio MCP 测试 Server（test-jar，供 kuul-boot E2E 复用）
kuul-memory/     MemoryServiceImpl, FileLongTermMemory, MemoryTools(save_memory, recall_memory)
kuul-storage/    KuulDatabase, SqliteWriteExecutor, JdbcSessionStore, JdbcToolInvocationRecorder, JdbcLlmCallRecorder, SessionArchiver
                 resources/db/migration/V1__init.sql
kuul-channel/    CliChannel
kuul-web/        controller/{Session,Agent,Profile,Memory,Tool,System}Controller, ApiKeyFilter, GlobalExceptionHandler, TraceIdFilter
kuul-cli/        KuulCommand + 子命令（轻命令在此实现；重命令委托 boot）
kuul-boot/       KuulMain, KuulApplication, KuulConfiguration(手工组装 Bean), TlsConfigurer
                 src/test/java/io/kuul/e2e/  Demo0…Demo5 E2E, LoadTestMain
```

**Structure Decision**：不新增模块（宪章 I）。`kuul-core` 提供接口和内存实现，使 US-1 ~ US-4 不依赖 SQLite；US-5 用 `kuul-storage` 的 JDBC 实现替换，
接口不变。`kuul-boot` 的 `KuulConfiguration` 用 `@Bean` 方法显式组装，不按类型扫描 `ChatModel`（宪章 VI）。

## Story → 模块与交付

| Story | 依赖 | 主要模块 | 关键交付 | 验收 |
|---|---|---|---|---|
| US-1 | 无 | core, provider, governance(ConfigLoader), boot | 领域模型、`ProviderService`、`ProviderRegistry`、`DefinitionOnlyToolCallback`、`SecretResolver`、`LlmCallRecorder` 接口 + 内存实现 | WireMock 契约测试；Demo 0 E2E（两个 Provider 按名称路由、无 Tool 被执行、密钥不泄露）；真实 Key 冒烟：DeepSeek 和 Kimi 都必须通过才能打 tag（不进 CI） |
| US-2 | US-1 | core(engine, ToolExecutor), governance(Policy/Audit/Redactor/ProfileLoader), tool(`http_get`, `write_file` + 文件 / 域名简化校验), channel, cli(`init`, `chat`) | ReAct 循环、六步管线骨架、内存版 Session + 会话锁、JSON 日志 + MDC trace_id | Demo 1 E2E + 审计 JSONL 有 `llm_call` / `tool_call` |
| US-3 | US-2 | memory, core(PromptBuilder 接入) | `MemoryService`、`FileLongTermMemory`（按 profile/userKey 隔离）、`MemoryTools` | Demo 2 E2E（重启后） + 隔离用例 |
| US-4 | US-2，可与 US-3 并行 | tool(file/shell/http 完整沙箱, MCP, plugin), core(ContextLoader 加载 SKILL.md), governance(通配符规则) | `SandboxCheckerImpl`、`McpClientService`（新旧两套客户端 + `auto` 回退，stdio → HTTP，重连）、`PluginToolScanner` | Demo 3 E2E + `SandboxBypassTest` |
| US-5 | US-1 ~ US-4 | storage, web, cli(全部命令), boot(TLS) | SQLite 存储替换内存实现、归档任务、10 端点、`ApiKeyFilter`、HTTPS、压测报告 | Demo 4、Demo 5 E2E；perf-report；新手 30 分钟 |

每个 Story 的 AI 易错点见 `docs/init/AIProgrammingGuide.md` §4，`/speckit-tasks` 时写进对应 task 的注意事项。

## Complexity Tracking

> **Fill ONLY if Constitution Check has violations that must be justified**

| Violation | Why Needed | Simpler Alternative Rejected Because |
|-----------|------------|-------------------------------------|
| （无） | | |
