---

description: "Task list for kuul core runtime (five capabilities + governance baseline)"
---

# Tasks: kuul 核心阶段运行时（五大能力 + 治理基线）

**Input**: Design documents from `specs/001-core-runtime/`

**Prerequisites**: [plan.md](plan.md)、[spec.md](spec.md)、[research.md](research.md)、[data-model.md](data-model.md)、[contracts/](contracts/)、[quickstart.md](quickstart.md)

**Tests**: **必需**。宪章 VIII 要求每个 task 先写失败的测试再实现；ReAct 分支用 `ScriptedProvider`，LLM 和外部 HTTP 用 WireMock，MCP 用本地 stdio 测试 Server；自动化测试禁止调用真实模型。

**Organization**: 按 User Story 分组。Story 之间**有依赖**（US-1 → US-2 →（US-3 ∥ US-4）→ US-5，spec 只标依赖、不标优先级），因此不是每个 Story 都能脱离前一个单独交付，但每个 Story 结束时都有独立的 Demo / E2E 验收。

## Format: `[ID] [P?] [Story] Description`

- **[P]**：可并行（不同文件，不依赖未完成的任务）
- **[Story]**：所属 User Story（US1 ~ US5），对应 spec.md 的 User Story 1 ~ 5
- 每个 task 只改 1–2 个文件；描述里给出确切路径

## Path Conventions

- 10 个 Maven 模块，包名 `io.kuul.<模块>`；主代码 `<module>/src/main/java/io/kuul/<module>/…`，测试 `<module>/src/test/java/io/kuul/<module>/…`
- 版本统一在根 `pom.xml` 管理，子模块不写版本号
- 字段约束以 [data-model.md](data-model.md) 为准，task 中用 `data-model.md Entity.field` 引用，不重复抄写

## 每个 task 的固定动作

1. 先写测试，运行并确认因正确的原因失败；
2. 实现，`./mvnw -q -pl <module> -am test` 变绿；
3. `scripts/verify.sh --fast`；
4. 每个 task 最多修 3 次，仍失败就停下来问人；不得放宽测试或守卫。

---

## Phase 1: Setup (Shared Infrastructure)

**Purpose**: 依赖与构建配置。骨架已存在（10 模块能编译、测试、打包），这里只补本特性需要的依赖。

- [x] T001 Add `tools.jackson.core:jackson-databind` (Jackson 3, version from Boot BOM) to `kuul-core/pom.xml`; kuul-core must stay free of Spring and Spring AI (constitution III)
- [x] T002 Configure `maven-jar-plugin` `test-jar` goal in `kuul-core/pom.xml` so other modules can reuse `io.kuul.core.testing` fixtures (scope `test`, `<type>test-jar</type>`)
- [x] T002a Configure the `test-jar` goal in `kuul-tool/pom.xml` and add `kuul-tool` `test-jar` (scope `test`) to `kuul-boot/pom.xml`, so Demo 3 (T103) can start the MCP test servers from T086
- [x] T003 [P] Add WireMock (`org.wiremock:wiremock-standalone`, test scope) to root `pom.xml` `dependencyManagement`; run `./mvnw dependency:tree` and pick a version that works with Boot 4.0.10 / Jetty 12 before pinning (research R9)
- [x] T004 [P] Add `com.networknt:json-schema-validator` (no explicit version: align with the 3.0.8 that MCP SDK 2.2.0 brings, research R3) to `kuul-governance/pom.xml`
- [x] T005 [P] Add a `smoke` Maven profile to `kuul-provider/pom.xml`: default Surefire run excludes `**/*SmokeTest.java`; `-Psmoke` runs only them
- [x] T006 [P] Add `kuul-governance` and `kuul-storage` dependencies to `kuul-cli/pom.xml` (light commands read profiles / SQLite without Spring); confirm the shaded `-exec.jar` still builds and `kuul-cli` still does not depend on `kuul-boot` (verify.sh C1)
- [x] T007 [P] Enable JSON structured logging with `trace_id` from MDC in `kuul-boot/src/main/resources/application.yaml` (look up the Boot 4 `logging.structured.*` property names first; app logs to `.kuul/logs/app/`)

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: `kuul-core` 的领域模型与模块间接口（[contracts/core-spi.md](contracts/core-spi.md)），以及所有 Story 共用的测试夹具。

**⚠️ CRITICAL**: 任何 Story 开工前必须完成。

- [x] T008 [P] Create `Message` + `Role` and `ToolCall` records in `kuul-core/src/main/java/io/kuul/core/model/Message.java` and `kuul-core/src/main/java/io/kuul/core/model/ToolCall.java` (data-model.md `Message.role`, `Message.toolCallId`, `Message.content`, `Message.toolCalls`, `ToolCall.arguments`; compact-constructor validation for the TOOL/toolCallId rule)
- [x] T009 [P] Create `ToolResult` + `ToolStatus` in `kuul-core/src/main/java/io/kuul/core/model/ToolResult.java` (data-model.md `ToolResult.status`, `ToolResult.retryable`, `ToolResult.error`)
- [x] T010 [P] Create `ToolSpec` with `Risk` and `ToolSource` enums in `kuul-core/src/main/java/io/kuul/core/model/ToolSpec.java` (data-model.md `ToolSpec.risk`, `ToolSpec.source`, `ToolSpec.inputSchema`)
- [x] T011 [P] Create `Profile` record tree (identity, provider ref, tools, skills, policy, channels, bootstrap, settings with defaults `max_iterations=10`, `max_history_turns=20`) in `kuul-core/src/main/java/io/kuul/core/model/Profile.java` per [contracts/config-schemas.md](contracts/config-schemas.md)
- [x] T012 [P] Create `AgentRequest`, `AgentResponse`, `StopReason` in `kuul-core/src/main/java/io/kuul/core/model/AgentRequest.java` and `kuul-core/src/main/java/io/kuul/core/model/AgentResponse.java` (data-model.md `AgentResponse.stopReason`)
- [x] T013 [P] Create `Session` + `SessionStatus` in `kuul-core/src/main/java/io/kuul/core/model/Session.java` (data-model.md `sessions.status`, `sessions.tenant_id`, `sessions.channel`)
- [x] T014 [P] Write `UserIdTest` in `kuul-core/src/test/java/io/kuul/core/model/UserIdTest.java`: valid ids, rejects `.`/`..`, path separators, >64 chars, empty (research R5)
- [x] T015 Implement `UserId` value object in `kuul-core/src/main/java/io/kuul/core/model/UserId.java` (data-model.md `Memory` userKey rule; reject, never escape)
- [x] T016 [P] Create `ProviderService`, `ProviderRegistry`, `ProviderRequest`, `ProviderResponse` (with `Usage`), `ProviderException` in `kuul-core/src/main/java/io/kuul/core/provider/` (one file per type; data-model.md `ProviderResponse.usage` nullable tokens)
- [x] T017 [P] Create `KuulTool`, `ToolRegistry`, `ToolContext`, `PolicyGuard` (+ `PolicyDecision`), `SandboxChecker` (+ `SandboxDecision`) interfaces in `kuul-core/src/main/java/io/kuul/core/tool/`
- [x] T018 [P] Create `MemoryService`, `MemoryContext`, `LongTermMemory`, `MemoryScope`, `RecallMode` in `kuul-core/src/main/java/io/kuul/core/memory/` (`MemoryScope` = profile + `UserId`)
- [x] T019 [P] Create `AuditEvent`, `AuditSink`, `LlmCall`, `LlmCallRecorder`, `ToolInvocation`, `ToolInvocationRecorder` in `kuul-core/src/main/java/io/kuul/core/audit/` (data-model.md `AuditEvent.actor`, `AuditEvent.user_id`, `AuditEvent.action`, `AuditEvent.tenant_id`; `tool_invocations.status`; `llm_calls.status`)
- [x] T020 [P] Create `SessionStore` interface in `kuul-core/src/main/java/io/kuul/core/session/SessionStore.java` per core-spi
- [x] T021 [P] Create `TraceContext` (generate trace id, put/clear MDC key `trace_id`) in `kuul-core/src/main/java/io/kuul/core/TraceContext.java`
- [x] T022 [P] Implement `InMemoryLlmCallRecorder`, `InMemoryToolInvocationRecorder` and `InMemoryAuditSink` in `kuul-core/src/main/java/io/kuul/core/audit/` (recorders used until US-5 replaces them; the audit sink until US-2 adds `JsonlAuditSink`)
- [x] T023 Create test fixtures `ScriptedProvider` (returns scripted `ProviderResponse`s in order, can throw `ProviderException`, records requests) and `FakeTool` (configurable result / exception / delay) in `kuul-core/src/test/java/io/kuul/core/testing/ScriptedProvider.java` and `kuul-core/src/test/java/io/kuul/core/testing/FakeTool.java`

**Checkpoint**: `./mvnw -pl kuul-core test` 绿；`verify.sh --fast` 绿（C3：kuul-core 无 Spring AI）。

---

## Phase 3: User Story 1 - 对接 LLM（Depends on: 无）

**Goal**: 按名称声明并调用 OpenAI 兼容 Provider；每次调用生成 `LlmCall`；密钥只从环境变量 / 密钥文件注入；Spring AI 绝不执行 Tool（宪章 IV v1.1.0）。

**Independent Test**: WireMock 契约测试（`./mvnw -pl kuul-provider -am test`）；**Demo 0**（按名称对接模型）E2E `Demo0ProviderE2ETest`；真实 Key 冒烟 `-Psmoke`：DeepSeek 和 Kimi 都必须通过才能打 tag `us-1`（不进 CI）。见 [quickstart.md](quickstart.md) US-1。

### Tests for User Story 1 ⚠️ 先写、先失败

- [x] T024 [P] [US1] Write `SecretResolverTest` in `kuul-governance/src/test/java/io/kuul/governance/config/SecretResolverTest.java`: `${ENV}`, `${file:…}` (trailing newline stripped), missing env → message names file + JSON pointer + variable, plaintext value under a sensitive key → rejected
- [x] T025 [P] [US1] Write `ConfigLoaderTest` in `kuul-governance/src/test/java/io/kuul/governance/config/ConfigLoaderTest.java`: parses `providers`/`sandbox`/`server`/`session`/`agent` from a sample `kuul.yaml`; schema violations report a JSON pointer
- [x] T026 [P] [US1] Write `OpenAiCompatibleProviderContractTest` (WireMock) in `kuul-provider/src/test/java/io/kuul/provider/OpenAiCompatibleProviderContractTest.java`: plain text reply; `tool_calls` parsed into `ToolCall`s **and no `ToolCallback.call` invoked**; usage mapped (null when absent); HTTP 5xx / timeout → `ProviderException`; request carries tool definitions
- [x] T027 [P] [US1] Write `ProviderRegistryImplTest` in `kuul-provider/src/test/java/io/kuul/provider/ProviderRegistryImplTest.java`: two named providers routed independently; unknown name → clear error; unsupported `type` (e.g. `anthropic`, extension phase per spec FR-002) → config error naming the field path
- [x] T028 [P] [US1] Write `RecordingProviderServiceTest` in `kuul-provider/src/test/java/io/kuul/provider/RecordingProviderServiceTest.java`: exactly one `LlmCall` per `chat` on success and on failure (data-model.md `llm_calls.status`, `llm_calls.prompt_tokens`, `llm_calls.latency_ms`)

### Implementation for User Story 1

- [x] T029 [P] [US1] Implement `SecretResolver` in `kuul-governance/src/main/java/io/kuul/governance/config/SecretResolver.java` ([contracts/config-schemas.md](contracts/config-schemas.md) "密钥规则")
- [x] T030 [P] [US1] Write JSON Schema for `kuul.yaml` in `kuul-governance/src/main/resources/schema/kuul.schema.json` (providers, sandbox, server incl. `tls`, session, agent)
- [x] T031 [US1] Implement `ConfigLoader` + `KuulConfig` records in `kuul-governance/src/main/java/io/kuul/governance/config/ConfigLoader.java` and `kuul-governance/src/main/java/io/kuul/governance/config/KuulConfig.java` (YAML → schema validate → resolve secrets; `provider.fallback` ignored with a warning, constitution II)
- [x] T032 [P] [US1] Implement `DefinitionOnlyToolCallback` (exposes `ToolDefinition` from `ToolSpec`; `call(...)` throws `IllegalStateException`) in `kuul-provider/src/main/java/io/kuul/provider/DefinitionOnlyToolCallback.java` (research R1)
- [x] T033 [P] [US1] Implement `SpringAiMessageMapper` (kuul `Message`/`ToolSpec` ↔ Spring AI messages / tool definitions / `AssistantMessage.ToolCall`) in `kuul-provider/src/main/java/io/kuul/provider/SpringAiMessageMapper.java`; verify Spring AI 2.0.3 types against the local sources jar before writing
- [x] T034 [US1] Implement `OpenAiCompatibleProvider` in `kuul-provider/src/main/java/io/kuul/provider/OpenAiCompatibleProvider.java`: build `OpenAiChatModel` via `OpenAiChatModel.builder()` + `OpenAiChatOptions` (baseUrl, apiKey, model); call **only** `ChatModel.call(Prompt)`; never `ChatClient`; wrap failures in `ProviderException`
- [x] T035 [US1] Implement `RecordingProviderService` decorator (timing, usage, `LlmCallRecorder`, `AuditSink` `llm_call` event) in `kuul-provider/src/main/java/io/kuul/provider/RecordingProviderService.java`
- [x] T036 [US1] Implement `ProviderRegistryImpl` (reads `KuulConfig.providers`, creates one decorated provider per name in code, `Map<String, ProviderService>`; no bean-type lookup, constitution VI) in `kuul-provider/src/main/java/io/kuul/provider/ProviderRegistryImpl.java`
- [x] T037 [US1] Wire `ConfigLoader` and `ProviderRegistry` as explicit `@Bean` methods in `kuul-boot/src/main/java/io/kuul/boot/KuulConfiguration.java` (workspace path from `--workspace`, default `.kuul/`)
- [x] T038 [P] [US1] Write `RealProviderSmokeTest` (DeepSeek and Kimi, each `assumeTrue` its env var so CI stays green) in `kuul-provider/src/test/java/io/kuul/provider/RealProviderSmokeTest.java`; before tag `us-1` a human runs `-Psmoke` with **both** keys set and **both** must pass (spec FR-002); a skipped provider blocks the tag
- [x] T038a [US1] Write `Demo0ProviderE2ETest` (Demo 0：按名称对接模型; constitution VIII) in `kuul-boot/src/test/java/io/kuul/e2e/Demo0ProviderE2ETest.java`: temp workspace whose `kuul.yaml` declares two providers `deepseek` and `kimi` pointing at two WireMock stubs, keys given as `${file:<tmp>/*.key}`; boot the Spring context from `KuulConfiguration` (T037, in-memory recorders from T022, no web server); via `ProviderRegistry.get(name)` assert: (1) each name hits only its own stub and returns its text reply, (2) a stubbed `tool_calls` reply comes back as `ToolCall`s with no `ToolCallback.call` invoked, (3) exactly one `LlmCall` per call with status, tokens, latency, (4) the stub saw `Authorization: Bearer <key>` while the key string appears in no recorded `LlmCall`, no audit event and no captured log line; print each provider's reply so the run is demonstrable

**Checkpoint**: 契约测试全绿；Demo 0 E2E 绿；`verify.sh --fast` 的 4 条 C4 守卫全部 PASS（含 "tool callbacks handed to the model are DefinitionOnlyToolCallback"）；DeepSeek 和 Kimi 冒烟都通过并如实记录（任一跳过或失败都不能打 tag `us-1`）。

---

## Phase 4: User Story 2 - ReAct 循环 + 治理骨架（Depends on: US-1）

**Goal**: 自研 ReAct 循环；所有 Tool 走 `ToolExecutor` 六步管线（a 查找 → b 授权 → c 校验 → d 执行 → e 记录 → f 回填，research R8）；默认拒绝；每次调用写 JSONL 审计；`kuul init` 与 `kuul chat` 可用。

**Independent Test**: **Demo 1**（查天气写日报）E2E；审计 JSONL 中有同一 `trace_id` 的 `llm_call` 与 `tool_call`。见 [quickstart.md](quickstart.md) US-2。

**AI 易错点**（AIProgrammingGuide §4.2）：让 Spring AI 执行 Tool（C4）；Tool 调用跳过 `PolicyGuard` 或审计（C5）；异常从循环里抛出。

### Tests for User Story 2 ⚠️ 先写、先失败

- [x] T039 [P] [US2] Write `ToolOutputFenceTest` in `kuul-core/src/test/java/io/kuul/core/engine/ToolOutputFenceTest.java`: wraps with fixed delimiters; delimiter text inside the output is escaped (data-model.md `ToolResult` fencing)
- [x] T040 [P] [US2] Write `ToolExecutorTest` in `kuul-core/src/test/java/io/kuul/core/tool/ToolExecutorTest.java` using `FakeTool`: unknown tool → `NOT_FOUND`; policy deny → `DENIED` and tool never executed; schema-invalid / malformed args → `INVALID`; tool exception → `ERROR` (no throw); retryable error retried with exponential backoff (200 ms × 2ⁿ) ≤ 3 times; a tool running past `agent.tool_timeout` (default 30 s, [contracts/config-schemas.md](contracts/config-schemas.md)) → `TIMEOUT`; **every** path records exactly one `ToolInvocation` and one `AuditEvent` (core-spi invariant 2)
- [x] T041 [P] [US2] Write `PromptBuilderTest` in `kuul-core/src/test/java/io/kuul/core/engine/PromptBuilderTest.java`: order identity(SOUL.md) → AGENTS.md → USER.md → (Skills slot) → (memory slot) → history; history is used exactly as `MemoryService.context` returns it (PromptBuilder does not cut it; truncation belongs to `MemoryService`, T073); tool definitions = profile-allowed tools only
- [x] T042 [P] [US2] Write `ReActLoopTest` with `ScriptedProvider` in `kuul-core/src/test/java/io/kuul/core/engine/ReActLoopTest.java`: final answer; one tool call then answer; several tool calls executed in order; `MAX_ITERATIONS`; `DEADLINE_EXCEEDED`; `PROVIDER_ERROR`; denied tool result fed back to the model; no exception escapes (data-model.md `AgentResponse.stopReason`)
- [x] T043 [P] [US2] Write `AgentServiceImplTest` in `kuul-core/src/test/java/io/kuul/core/engine/AgentServiceImplTest.java`: reuses the active session for (channel, user, profile); creates one otherwise; full message chain (incl. tool_calls and tool results) appended to the session; concurrent call on the same session fails fast with `SessionBusyException`
- [x] T044 [P] [US2] Write `RedactorTest` and `JsonlAuditSinkTest` in `kuul-governance/src/test/java/io/kuul/governance/audit/RedactorTest.java` and `kuul-governance/src/test/java/io/kuul/governance/audit/JsonlAuditSinkTest.java` (data-model.md §4 redaction rule; one JSON line per event in `logs/audit/audit-YYYY-MM-DD.jsonl`; `AuditEvent.actor` never contains a raw API key)
- [x] T045 [P] [US2] Write `PolicyGuardImplTest` (exact-name allow-list, default deny with reason) in `kuul-governance/src/test/java/io/kuul/governance/policy/PolicyGuardImplTest.java`
- [x] T046 [P] [US2] Write `ProfileLoaderTest` in `kuul-governance/src/test/java/io/kuul/governance/profile/ProfileLoaderTest.java`: valid default profile; bad field → JSON pointer; unknown provider; missing bootstrap file; plaintext secret rejected; one bad profile does not block others
- [x] T047 [P] [US2] Write `HttpGetToolTest` and `WriteFileToolTest` (WireMock host, temp dir) in `kuul-tool/src/test/java/io/kuul/tool/builtin/HttpGetToolTest.java` and `kuul-tool/src/test/java/io/kuul/tool/builtin/WriteFileToolTest.java`: non-whitelisted host denied; path outside allowed root denied (basic check; full hardening in US-4)
- [x] T048 [P] [US2] Write `InitCommandTest` in `kuul-cli/src/test/java/io/kuul/cli/InitCommandTest.java`: creates the workspace tree from data-model.md §2; second run skips existing files with a notice and changes nothing

### Implementation for User Story 2

- [x] T049 [P] [US2] Implement `ToolOutputFence` in `kuul-core/src/main/java/io/kuul/core/engine/ToolOutputFence.java`
- [x] T050 [US2] Implement `ToolExecutor` (steps a–f; JSON Schema arg validation via a small `ArgumentValidator` port so kuul-core stays dependency-light; virtual-thread timeout from `agent.tool_timeout`, default 30 s; retry backoff 200 ms × 2ⁿ, at most 3 retries) in `kuul-core/src/main/java/io/kuul/core/tool/ToolExecutor.java`
- [x] T051 [P] [US2] Implement `ContextLoader` (re-reads bootstrap files every turn; Skills hook left empty for US-4) in `kuul-core/src/main/java/io/kuul/core/engine/ContextLoader.java`
- [x] T052 [US2] Implement `PromptBuilder` in `kuul-core/src/main/java/io/kuul/core/engine/PromptBuilder.java` (history and memory slot both come from `MemoryService.context`; until US-3 a minimal `MemoryService` returns the last `max_history_turns` turns and no memory, so truncation lives in one place)
- [x] T053 [US2] Implement `ReActLoop` (iteration count, deadline, message accumulation, tool calls through `ToolExecutor` only) in `kuul-core/src/main/java/io/kuul/core/engine/ReActLoop.java`
- [x] T054 [P] [US2] Implement `InMemorySessionStore` and `SessionLocks` in `kuul-core/src/main/java/io/kuul/core/session/InMemorySessionStore.java` and `kuul-core/src/main/java/io/kuul/core/session/SessionLocks.java`
- [x] T055 [US2] Implement `AgentServiceImpl` (trace id via `TraceContext`, session lookup/creation, lock, loop) in `kuul-core/src/main/java/io/kuul/core/engine/AgentServiceImpl.java`
- [x] T056 [P] [US2] Implement `Redactor` and `JsonlAuditSink` (append-only, daily file, flush per event; data-model.md `AuditEvent.summary` ≤ 1KB, `AuditEvent.timestamp` ISO-8601 UTC, `AuditEvent.actor` never the raw key; redaction per data-model.md §4 "Redactor 规则") in `kuul-governance/src/main/java/io/kuul/governance/audit/Redactor.java` and `kuul-governance/src/main/java/io/kuul/governance/audit/JsonlAuditSink.java`
- [x] T057 [P] [US2] Implement `PolicyGuardImpl` (exact names; wildcard support comes in US-4) in `kuul-governance/src/main/java/io/kuul/governance/policy/PolicyGuardImpl.java`
- [x] T058 [P] [US2] Write Profile JSON Schema in `kuul-governance/src/main/resources/schema/profile.schema.json` (data-model.md `Profile.name` pattern and file-name match, `Profile.provider.name`, `Profile.tools`, `Profile.skills`, `Profile.policy`)
- [x] T059 [US2] Implement `ProfileLoader` and `ProfileRegistry` (data-model.md `Profile.provider.name` must exist in `kuul.yaml`, `Profile.skills` must exist on disk, plaintext-secret rejection; an invalid Profile is reported with file + field path and skipped without blocking others) in `kuul-governance/src/main/java/io/kuul/governance/profile/ProfileLoader.java` and `kuul-governance/src/main/java/io/kuul/governance/profile/ProfileRegistry.java`
- [x] T060 [P] [US2] Implement `JsonSchemaArgumentValidator` (networknt, Draft 2020-12) adapting the `ArgumentValidator` port in `kuul-governance/src/main/java/io/kuul/governance/schema/JsonSchemaArgumentValidator.java`
- [x] T061 [US2] Implement `BuiltinToolAdapter` (turns `@Tool` methods into `KuulTool`s; uses Spring AI only for schema generation; risk from a `@KuulRisk` annotation) and `ToolRegistryImpl` in `kuul-tool/src/main/java/io/kuul/tool/BuiltinToolAdapter.java` and `kuul-tool/src/main/java/io/kuul/tool/ToolRegistryImpl.java`
- [x] T062 [US2] Implement `http_get` (JDK `HttpClient`, `Redirect.NEVER`) and `write_file` (HIGH) in `kuul-tool/src/main/java/io/kuul/tool/builtin/HttpTools.java` and `kuul-tool/src/main/java/io/kuul/tool/builtin/FileTools.java`
- [x] T063 [US2] Implement simplified `SandboxCheckerImpl` (host whitelist + path root after `toRealPath`) in `kuul-tool/src/main/java/io/kuul/tool/sandbox/SandboxCheckerImpl.java`
- [x] T064 [P] [US2] Add a `verify.sh` guard: production code outside `ToolExecutor` must not call `KuulTool.execute` (core-spi invariant 1) in `scripts/verify.sh`
- [x] T065 [P] [US2] Implement `CliChannel` (stdin/stdout loop, `/quit`, single `--message` mode) in `kuul-channel/src/main/java/io/kuul/channel/CliChannel.java`
- [x] T066 [US2] Implement `InitCommand` + workspace templates (`kuul.yaml`, `mcp_servers.yaml`, `AGENTS.md`, `SOUL.md`, `USER.md`, `profiles/default.yaml`) in `kuul-cli/src/main/java/io/kuul/cli/InitCommand.java` and `kuul-cli/src/main/resources/workspace-template/`
- [x] T067 [US2] Add heavy-command hand-off: `HeavyCommandRunner` SPI loaded with `ServiceLoader` (exec jar prints "requires kuul.jar") plus `ChatCommand` in `kuul-cli/src/main/java/io/kuul/cli/HeavyCommandRunner.java` and `kuul-cli/src/main/java/io/kuul/cli/ChatCommand.java`; register subcommands in `KuulCommand`
- [x] T068 [US2] Implement the boot side of the hand-off (`BootHeavyCommandRunner` starting `KuulApplication`, `META-INF/services` entry) in `kuul-boot/src/main/java/io/kuul/boot/BootHeavyCommandRunner.java` and `kuul-boot/src/main/resources/META-INF/services/io.kuul.cli.HeavyCommandRunner`
- [x] T069 [US2] Wire engine, governance, tools and CLI channel as explicit beans in `kuul-boot/src/main/java/io/kuul/boot/KuulConfiguration.java`
- [x] T070 [US2] Write `Demo1WeatherReportE2ETest` (WireMock model scripted to call `http_get` then `write_file`; WireMock weather API; asserts report file, session chain, audit lines with one `trace_id`; negative run without `write_file` grant shows `policy_denied`; captured application log lines of the run carry the same `trace_id`, spec FR-014) in `kuul-boot/src/test/java/io/kuul/e2e/Demo1WeatherReportE2ETest.java`

**Checkpoint**: Demo 1 E2E 绿；`verify.sh` 全量绿；`kuul-reviewer` PASS；按 quickstart US-2 手动跑一次。

---

## Phase 5: User Story 3 - Memory（Depends on: US-2；可与 US-4 并行）

**Goal**: 按 (Profile, 用户) 隔离的 `MEMORY.md`；`save_memory` / `recall_memory` 作为普通 `KuulTool` 走管线；不缓存，每轮重读。

**Independent Test**: **Demo 2**（重启后仍记得偏好）+ 跨用户 / 跨 Profile 隔离用例。见 [quickstart.md](quickstart.md) US-3。

**AI 易错点**（AIProgrammingGuide §4.3）：`save_memory` 直接写文件绕过管线；给 `MEMORY.md` 加缓存；改 `PromptBuilder` 弄坏 US-2 的测试。

### Tests for User Story 3 ⚠️ 先写、先失败

- [x] T071 [P] [US3] Write `FileLongTermMemoryTest` in `kuul-memory/src/test/java/io/kuul/memory/FileLongTermMemoryTest.java`: path is `memory/<profile>/<userKey>/MEMORY.md`; append adds/reuses the date heading; concurrent appends from 20 virtual threads lose nothing; `load` keeps the last 4000 chars on a line boundary; keyword `recall` is case-insensitive and returns the date heading; `SEMANTIC` throws; a crafted scope cannot escape `memory/` (data-model.md `Memory` format and limits)
- [x] T072 [P] [US3] Write `MemoryToolsTest` in `kuul-tool/src/test/java/io/kuul/tool/builtin/MemoryToolsTest.java` (moved from `kuul-memory` 2026-12-04): both tools run through `ToolExecutor`, are denied when not granted, and produce audit + invocation records
- [x] T073 [P] [US3] Write `MemoryServiceImplTest` in `kuul-memory/src/test/java/io/kuul/memory/MemoryServiceImplTest.java`: `context(session)` returns truncated history plus the memory of the session's (profile, user); a write is visible on the very next call (no cache)

### Implementation for User Story 3

- [x] T074 [US3] Implement `FileLongTermMemory` (in-process lock per scope + `FileChannel.lock`; data-model.md `Memory.append` date-heading format and same-day reuse, `Memory.load` last 4000 chars on a line boundary, `Memory.recall` KEYWORD only) in `kuul-memory/src/main/java/io/kuul/memory/FileLongTermMemory.java`
- [x] T075 [US3] Implement `MemoryServiceImpl` in `kuul-memory/src/main/java/io/kuul/memory/MemoryServiceImpl.java`
- [x] T076 [US3] Implement `MemoryTools` (`save_memory`, `recall_memory`, LOW risk, scope taken from `ToolContext`, never from tool arguments) in `kuul-tool/src/main/java/io/kuul/tool/builtin/MemoryTools.java` (moved from `kuul-memory` 2026-12-04 to keep every Tool in `kuul-tool`, constitution; the memory capability stays in `kuul-memory`)
- [x] T077 [US3] Add memory-slot assertions to `kuul-core/src/test/java/io/kuul/core/engine/PromptBuilderTest.java` and make them pass in `kuul-core/src/main/java/io/kuul/core/engine/PromptBuilder.java` (memory injected after Skills, before history; all US-2 tests still green)
- [x] T078 [US3] Wire `MemoryServiceImpl` and register `MemoryTools` in `kuul-boot/src/main/java/io/kuul/boot/KuulConfiguration.java`; grant `save_memory`, `recall_memory` in `kuul-cli/src/main/resources/workspace-template/profiles/default.yaml`
- [x] T079 [US3] Write `Demo2MemoryAcrossRestartE2ETest` (two Spring contexts sharing one workspace; second user and second profile do not see the memory) in `kuul-boot/src/test/java/io/kuul/e2e/Demo2MemoryAcrossRestartE2ETest.java`

**Checkpoint**: Demo 2 E2E 绿（含重启与隔离）；US-2 测试无回归；`verify.sh` + `kuul-reviewer` PASS。

---

## Phase 6: User Story 4 - Tool 体系 + 完整沙箱（Depends on: US-2；可与 US-3 并行）

**Goal**: 文件 / Shell / HTTP 沙箱加固；通配符授权（HIGH 风险除外）；MCP 新旧两套客户端 + `auto` 回退；Java 插件；SKILL.md 作为上下文加载。

**Independent Test**: **Demo 3**（SKILL.md + MCP）+ `SandboxBypassTest` 负面用例集。见 [quickstart.md](quickstart.md) US-4。

**AI 易错点**（AIProgrammingGuide §4.4）：Shell 用 `bash -c`；只比对第一个词就放行；路径没解析符号链接；自动跟随重定向；把 SKILL.md 当成 Tool。

### Tests for User Story 4 ⚠️ 先写、先失败

- [x] T080 [P] [US4] Write `FileSandboxTest` in `kuul-tool/src/test/java/io/kuul/tool/sandbox/FileSandboxTest.java`: `../` traversal, symlink pointing outside the root, file over `max_file_bytes`, non-existent parent resolved safely
- [x] T081 [P] [US4] Write `ShellToolTest` in `kuul-tool/src/test/java/io/kuul/tool/builtin/ShellToolTest.java`: rejects `;`, `|`, `&`, `$(`, backtick, `>`/`<` redirects, non-whitelisted first arg; runs whitelisted command as an argument array; timeout kills the process; output truncated at 64KB with a marker
- [x] T082 [P] [US4] Write `HttpSandboxTest` (WireMock) in `kuul-tool/src/test/java/io/kuul/tool/sandbox/HttpSandboxTest.java`: redirect to non-whitelisted host denied at that hop; redirect chain within whitelist followed up to `max_redirects`; `file:`/`ftp:` schemes denied; `*.internal.example` wildcard matches subdomains only; response body cap
- [x] T083 [P] [US4] Write `PolicyWildcardTest` in `kuul-governance/src/test/java/io/kuul/governance/policy/PolicyWildcardTest.java`: `github.*` grants LOW tools in that namespace; `*` and `<ns>.*` never grant HIGH tools (`shell`, `write_file`, `http_post`, MCP tools marked HIGH) (data-model.md `ToolSpec.risk`)
- [x] T084 [P] [US4] Write `PolicyNarrowingTest` in `kuul-governance/src/test/java/io/kuul/governance/profile/PolicyNarrowingTest.java`: profile `policy` is intersected with global `sandbox`; a wider profile value never widens access（实施说明：收窄在检查时由 `SandboxCheckerImpl` 统一执行，测试落在 `kuul-tool/src/test/java/io/kuul/tool/sandbox/PolicyNarrowingTest.java`，见 STATE.md 2026-12-04 决策）
- [x] T085 [P] [US4] Write `SkillLoadingTest` in `kuul-core/src/test/java/io/kuul/core/engine/SkillLoadingTest.java`: referenced SKILL.md bodies injected in the Skills slot; frontmatter `name`/`description` required; a Skill never adds tools to the registry or the allow-list
- [x] T086 [P] [US4] Create two stdio MCP test servers (legacy API exposing `list_pull_requests`/`post_message`; modern 2026-07-28 API exposing the same tools) in `kuul-tool/src/test/java/io/kuul/tool/mcp/testserver/LegacyTestServer.java` and `kuul-tool/src/test/java/io/kuul/tool/mcp/testserver/ModernTestServer.java`
- [x] T087 [US4] Write `McpClientServiceTest` in `kuul-tool/src/test/java/io/kuul/tool/mcp/McpClientServiceTest.java`: `protocol: 2025-11-25` and `2026-07-28` each talk to their server; `auto` uses modern first and falls back to legacy; tools registered as `<server>.<tool>`; server down at startup does not block and reconnects with backoff; calls go through `KuulTool` only; `transport: http` against each test server exposed over the SDK's HTTP server transport (legacy Streamable HTTP and modern) (research R2)
- [x] T088 [P] [US4] Write `PluginToolScannerTest` (builds a tiny JAR with an `@Tool` class into a temp `plugins/` dir) in `kuul-tool/src/test/java/io/kuul/tool/plugin/PluginToolScannerTest.java`

### Implementation for User Story 4

- [x] T089 [US4] Complete `SandboxCheckerImpl` (file: normalize + `toRealPath` + size; shell: argument array check + metacharacter rejection; http: scheme + wildcard host; new `checkRedirect(profile, tool, URI)` that applies the same host rules to a redirect target, [contracts/core-spi.md](contracts/core-spi.md)) in `kuul-tool/src/main/java/io/kuul/tool/sandbox/SandboxCheckerImpl.java`
- [x] T090 [US4] Implement `ShellTool` (`ProcessBuilder` with argument list, never a shell interpreter; timeout; 64KB cap; HIGH) in `kuul-tool/src/main/java/io/kuul/tool/builtin/ShellTool.java`
- [x] T091 [US4] Add `read_file`, `list_dir` (LOW) to `kuul-tool/src/main/java/io/kuul/tool/builtin/FileTools.java`
- [x] T092 [US4] Add `http_post` (HIGH) and manual redirect following (≤ `sandbox.http.max_redirects`) to `kuul-tool/src/main/java/io/kuul/tool/builtin/HttpTools.java`; each hop is checked by calling `SandboxChecker.checkRedirect` (T089). `HttpTools` holds no host whitelist logic of its own (constitution V: governance stays in the pipeline and `SandboxChecker`)
- [x] T093 [US4] Add namespace wildcard matching that skips HIGH tools (data-model.md `Profile.tools`) to `kuul-governance/src/main/java/io/kuul/governance/policy/PolicyGuardImpl.java`
- [x] T094 [US4] Add sandbox intersection (data-model.md `Profile.policy` ∩ global `sandbox`; never widens) to `kuul-governance/src/main/java/io/kuul/governance/profile/ProfileLoader.java`（实施说明：不在 `ProfileLoader` 里预先求交集，而是在每次检查时取全局与 Profile 的交集，单点执行，见 T084 与 STATE.md）
- [x] T095 [P] [US4] Implement `SkillLoader` (frontmatter parse, validation) and hook it into `ContextLoader` in `kuul-core/src/main/java/io/kuul/core/engine/SkillLoader.java` and `kuul-core/src/main/java/io/kuul/core/engine/ContextLoader.java`
- [x] T096 [P] [US4] Write `mcp_servers.yaml` schema and `McpServersConfig` loader (transport, protocol, env/headers through `SecretResolver`, per-tool risk) in `kuul-governance/src/main/resources/schema/mcp-servers.schema.json` and `kuul-governance/src/main/java/io/kuul/governance/config/McpServersConfig.java`
- [x] T097 [US4] Implement legacy-protocol connector (`McpClient.sync`, `StdioClientTransport` / `HttpClientStreamableHttpTransport`, paginated `listTools`) in `kuul-tool/src/main/java/io/kuul/tool/mcp/LegacyMcpConnector.java`
- [x] T098 [US4] Implement 2026-07-28 connector (`io.modelcontextprotocol.modern.client`, `StdioMcpClientTransport` / `HttpClientMcpTransport`) in `kuul-tool/src/main/java/io/kuul/tool/mcp/ModernMcpConnector.java`; read the SDK 2.2.0 sources for the exact API first
- [x] T099 [US4] Implement `McpClientService` (per-server connector choice, `auto` fallback cached until reconnect, background reconnect with backoff, `McpTool` adapter named `<server>.<tool>`) in `kuul-tool/src/main/java/io/kuul/tool/mcp/McpClientService.java` and `kuul-tool/src/main/java/io/kuul/tool/mcp/McpTool.java`
- [x] T100 [US4] Implement `PluginToolScanner` (scans `.kuul/plugins/` classes loaded via `loader.path`, adapts `@Tool` beans through `BuiltinToolAdapter`, source `PLUGIN`) in `kuul-tool/src/main/java/io/kuul/tool/plugin/PluginToolScanner.java`
- [x] T101 [US4] Wire `McpClientService`, `PluginToolScanner` and the full tool set in `kuul-boot/src/main/java/io/kuul/boot/KuulConfiguration.java`
- [x] T102 [US4] Write `SandboxBypassTest` (every negative case from quickstart US-4, end to end through `ToolExecutor`, each denied and audited; includes `write_file` targeting `.kuul/USER.md`, which must be denied, spec FR-019) in `kuul-boot/src/test/java/io/kuul/e2e/SandboxBypassTest.java`
- [x] T103 [US4] Write `Demo3SkillMcpE2ETest` (SKILL.md + legacy test server via `protocol: auto`; scripted model calls `testsrv.list_pull_requests` then `testsrv.post_message`; both audited) in `kuul-boot/src/test/java/io/kuul/e2e/Demo3SkillMcpE2ETest.java`

**Checkpoint**: Demo 3 E2E + `SandboxBypassTest` 绿；`verify.sh`（Shell / HTTP 守卫）+ `kuul-reviewer` PASS。

---

## Phase 7: User Story 5 - Web Service + 收口（Depends on: US-1 ~ US-4）

**Goal**: SQLite 持久化（会话、调用记录）替换内存实现；10 个 REST 端点；API Key；可选 HTTPS；补齐 13 个 CLI 命令；压测报告。

**Independent Test**: **Demo 4**（REST 会话）、**Demo 5**（多端点 + 治理）E2E；重启恢复；压测报告。见 [quickstart.md](quickstart.md) US-5。

**AI 易错点**（AIProgrammingGuide §4.5）：调用记录只写日志不落库；`ddl-auto` 建表；API Key 不用常量时间比较；迁移到 SQLite 时丢了 `tool_calls`。

### Tests for User Story 5 ⚠️ 先写、先失败

- [x] T104 [P] [US5] Write `KuulDatabaseTest` in `kuul-storage/src/test/java/io/kuul/storage/KuulDatabaseTest.java`: Flyway migrates a fresh file; WAL and `busy_timeout` set; migration is idempotent
- [x] T105 [P] [US5] Write `JdbcSessionStoreTest` in `kuul-storage/src/test/java/io/kuul/storage/JdbcSessionStoreTest.java`: round-trips messages incl. tool_calls and tool results; only one active session per (channel, user, profile); archive is terminal; `archiveIdleBefore`; 100 concurrent appends via the write executor lose nothing (data-model.md `sessions.status`, `sessions.messages_json`, `sessions.archived_at`)
- [x] T106 [P] [US5] Write `JdbcRecordersTest` in `kuul-storage/src/test/java/io/kuul/storage/JdbcRecordersTest.java`: rows land in `tool_invocations` / `llm_calls` and are queryable by `session_id` and `trace_id` (data-model.md `tool_invocations.status`, `tool_invocations.params_json`, `llm_calls.prompt_tokens`)
- [x] T107 [P] [US5] Write `ApiKeyFilterTest` in `kuul-web/src/test/java/io/kuul/web/ApiKeyFilterTest.java`: missing / wrong key → 401 + `api_access` audit (`outcome=unauthorized`); authorized request → exactly one `api_access` audit with `outcome=ok` and the HTTP status, including 4xx/5xx responses (`outcome=error`); `/api/v1/health` open and not audited; key id is `key-<sha256 first 8>` (data-model.md `AuditEvent.actor`)
- [x] T108 [P] [US5] Write `SessionControllerTest` + `AgentControllerTest` (MockMvc) in `kuul-web/src/test/java/io/kuul/web/SessionControllerTest.java` and `kuul-web/src/test/java/io/kuul/web/AgentControllerTest.java` per [contracts/rest-api.md](contracts/rest-api.md): status codes, 32KB limit, invalid `userId` → 400, busy → 409, archived → 404; `stopReason=PROVIDER_ERROR` → 503 `PROVIDER_UNAVAILABLE`, `stopReason=DEADLINE_EXCEEDED` → 504 `DEADLINE_EXCEEDED`, both with the unified error body
- [x] T109 [P] [US5] Write `QueryControllersTest` (Profile, Memory, Tool, System) and `GlobalExceptionHandlerTest` in `kuul-web/src/test/java/io/kuul/web/QueryControllersTest.java` and `kuul-web/src/test/java/io/kuul/web/GlobalExceptionHandlerTest.java`: error body `{code, message, traceId, timestamp}`; `/health` 503 when a dependency is down
- [x] T110 [P] [US5] Write `LightCommandsTest` (`profile list|create|show|delete`, `session list`, `audit tail`) in `kuul-cli/src/test/java/io/kuul/cli/LightCommandsTest.java` per [contracts/cli.md](contracts/cli.md) incl. exit codes and error format
- [x] T111 [P] [US5] Write `TlsStartupTest` (self-signed PEM in test resources; HTTPS reachable; missing cert / missing password → startup fails with file + field) in `kuul-boot/src/test/java/io/kuul/boot/TlsStartupTest.java`

### Implementation for User Story 5

- [x] T112 [US5] Write Flyway migration `kuul-storage/src/main/resources/db/migration/V1__init.sql` (data-model.md `sessions.session_id`, `sessions.tenant_id` default `'default'`, `sessions.user_id`, `sessions.messages_json`, `sessions.archived_at`, the partial unique index on active sessions; `tool_invocations.*` and `llm_calls.*` columns and listed indexes)
- [x] T113 [US5] Implement `KuulDatabase` (`SQLiteDataSource`, WAL, `busy_timeout`, programmatic Flyway) and `SqliteWriteExecutor` in `kuul-storage/src/main/java/io/kuul/storage/KuulDatabase.java` and `kuul-storage/src/main/java/io/kuul/storage/SqliteWriteExecutor.java` (research R4)
- [x] T114 [US5] Implement `JdbcSessionStore` (`JdbcClient`, writes via `SqliteWriteExecutor`; data-model.md `sessions.status` transitions, `sessions.archived_at` set on archive, `sessions.messages_json` holds the full sequence incl. tool calls) in `kuul-storage/src/main/java/io/kuul/storage/JdbcSessionStore.java`
- [x] T115 [P] [US5] Implement `JdbcToolInvocationRecorder` and `JdbcLlmCallRecorder` (data-model.md `tool_invocations.params_json` redacted + truncated, `tool_invocations.result` / `tool_invocations.error` truncated to 4KB, `tool_invocations.attempts` incl. retries; `llm_calls.prompt_tokens` / `llm_calls.completion_tokens` nullable, `llm_calls.error` nullable) in `kuul-storage/src/main/java/io/kuul/storage/JdbcToolInvocationRecorder.java` and `kuul-storage/src/main/java/io/kuul/storage/JdbcLlmCallRecorder.java`
- [x] T116 [P] [US5] Implement `SessionArchiver` (scheduled, `session.idle_timeout`) in `kuul-storage/src/main/java/io/kuul/storage/SessionArchiver.java`
- [x] T117 [US5] Replace in-memory session store and recorders with the JDBC ones and schedule the archiver in `kuul-boot/src/main/java/io/kuul/boot/KuulConfiguration.java`
- [x] T118 [P] [US5] Implement `TraceIdFilter` (MDC + `X-Trace-Id`) and `ApiKeyFilter` (`KUUL_API_KEYS`, `MessageDigest.isEqual`; writes one `api_access` audit event per request after the response, method + path + status in `AuditEvent.summary`, spec FR-031) in `kuul-web/src/main/java/io/kuul/web/TraceIdFilter.java` and `kuul-web/src/main/java/io/kuul/web/ApiKeyFilter.java`
- [x] T119 [P] [US5] Implement `GlobalExceptionHandler` + `ErrorResponse` in `kuul-web/src/main/java/io/kuul/web/GlobalExceptionHandler.java` and `kuul-web/src/main/java/io/kuul/web/ErrorResponse.java`
- [x] T120 [US5] Implement `SessionController` in `kuul-web/src/main/java/io/kuul/web/controller/SessionController.java` (validate `userId` with `UserId`; DELETE archives, idempotent; map `AgentResponse.stopReason` `PROVIDER_ERROR` → 503, `DEADLINE_EXCEEDED` → 504 per [contracts/rest-api.md](contracts/rest-api.md))
- [x] T121 [P] [US5] Implement `AgentController` (invoke = new session, archived on completion; same `stopReason` → 503 / 504 mapping as T120) in `kuul-web/src/main/java/io/kuul/web/controller/AgentController.java`
- [x] T122 [P] [US5] Implement `ProfileController` and `ToolController` in `kuul-web/src/main/java/io/kuul/web/controller/ProfileController.java` and `kuul-web/src/main/java/io/kuul/web/controller/ToolController.java`
- [x] T123 [P] [US5] Implement `MemoryController` (`profile` + `userId` required) in `kuul-web/src/main/java/io/kuul/web/controller/MemoryController.java`
- [x] T124 [P] [US5] Implement `SystemController` + `HealthService` (database + providers, 30 s cache; `/info` with MCP status) in `kuul-web/src/main/java/io/kuul/web/controller/SystemController.java` and `kuul-web/src/main/java/io/kuul/web/HealthService.java`
- [x] T125 [US5] Implement `TlsConfigurer` (maps `server.tls` to a Spring Boot SSL bundle; password via `SecretResolver`) in `kuul-boot/src/main/java/io/kuul/boot/TlsConfigurer.java` (research R6)
- [x] T126 [P] [US5] Implement light commands `ProfileCommand` and `SessionListCommand` in `kuul-cli/src/main/java/io/kuul/cli/ProfileCommand.java` and `kuul-cli/src/main/java/io/kuul/cli/SessionListCommand.java`
- [x] T127 [P] [US5] Implement `AuditTailCommand` (`-n`, `-f`) in `kuul-cli/src/main/java/io/kuul/cli/AuditTailCommand.java`
- [x] T128 [US5] Implement heavy commands `serve`, `gateway`, `status`, `provider list`, `tool list` in `kuul-cli/src/main/java/io/kuul/cli/ServerCommands.java` and their runner branches in `kuul-boot/src/main/java/io/kuul/boot/BootHeavyCommandRunner.java`
- [x] T129 [US5] Make `kuul init` also create and migrate `data/kuul.db` via `KuulDatabase` in `kuul-cli/src/main/java/io/kuul/cli/InitCommand.java`
- [x] T130 [US5] Write `Demo4RestSessionE2ETest` (create → two messages → get → delete/archive; restart context and continue the same session with history intact) in `kuul-boot/src/test/java/io/kuul/e2e/Demo4RestSessionE2ETest.java`
- [x] T131 [US5] Write `Demo5GovernanceE2ETest` (`/info`, `/profiles`, `/tools`, `/memory`, `/agents/{name}/invoke`; bad key → 401; ungranted tool → denied; both found in audit JSONL and in `tool_invocations` by `trace_id`; finally grep the audit JSONL and the SQLite file for the test API key and the provider key → 0 hits, spec SC-006) in `kuul-boot/src/test/java/io/kuul/e2e/Demo5GovernanceE2ETest.java`
- [x] T132 [US5] Write `LoadTestMain` (virtual-thread HTTP client; 50 ms scripted provider; session-create P99, internal overhead, 100 concurrent sessions, 10 profiles × 4 h option) in `kuul-boot/src/test/java/io/kuul/perf/LoadTestMain.java` (research R10)
- [x] T133 [US5] Run the load test and write results, with unmet targets listed as known issues, to `specs/001-core-runtime/perf-report.md` (spec clarification Q2: not release-blocking)

**Checkpoint**: Demo 4、Demo 5 E2E 绿；`verify.sh` 全量绿；`kuul-reviewer` PASS；SQLite 中能查到 Demo 的 `llm_calls` / `tool_invocations`。

---

## Phase 8: Polish & Cross-Cutting Concerns

**Purpose**: 文档、站点状态、最终验收。

- [x] T134 [P] Update quick start with the real commands, HTTPS (built-in TLS and an Nginx reverse-proxy example, warning about plain-HTTP API keys) in `site/docs/quick-start.md` and `site/en/docs/quick-start.md`
- [x] T135 [P] Switch implemented features from `设计目标` / `design target` badges to `可用` / `available` across `site/docs/` and `site/en/docs/` (zh and en together)
- [x] T136 [P] Update `README.md` getting-started section to match the shipped CLI
- [x] T136a [P] Add a `Dockerfile` (JRE 21+, runs `kuul.jar serve`, workspace as a volume, secrets only via env) at the repo root and a "Docker" section in `site/docs/quick-start.md` and `site/en/docs/quick-start.md` (spec FR-047; checked in T137)
- [ ] T137 Run every section of [quickstart.md](quickstart.md) by hand on a clean machine (including the Docker run from T136a), time a newcomer setup against SC-007, and fix gaps in `specs/001-core-runtime/quickstart.md`
  - 部分完成（2026-12-04）：SC-007 仍缺证据——需要一名新手在全新机器上按快速开始计时，未做。已做的：在本机的全新空目录里（非全新机器）用真实 DeepSeek 跑了 US-2、US-3、US-5 三节与 Docker：全部通过。命令耗时：构建含测试 94 s（依赖已缓存，冷缓存下载时间未测）、`init` < 1 s、首轮对话 13 s、`serve` 启动约 4 s；按快速开始操作远低于 SC-007 的 30 分钟，但执行者不是新手。US-4 一节依赖仓库内测试 MCP Server，由 `Demo3SkillMcpE2ETest` 覆盖，未手动跑。
  - 修复：`alias` 改为绝对路径；`audit tail` 的预期写明 `policy_denied` 只在有 Tool 被拒时出现；写明 TLS 路径相对 `.kuul/`；补 Docker 一节；`init` 不再把 Flyway 的 INFO 日志和 SLF4J 警告打到终端（`KuulMain` 在 Spring 接管前把 Logback 根级别设为 WARN，`-exec.jar` 打入可选的 `slf4j-nop`，见 T137a）。
- [x] T137a Light commands print only their own output: `KuulMain` sets the Logback root to WARN before Spring takes over (`kuul-boot/src/main/java/io/kuul/boot/KuulMain.java`, test `KuulMainTest`); `slf4j-nop` as an optional dependency of `kuul-cli` for `-exec.jar` (`kuul-cli/pom.xml`). Found in T137.
- [x] T138 Run `/speckit-analyze` and the full `scripts/verify.sh`, then the `kuul-reviewer` subagent on the whole branch; record outcomes in `docs/loop/STATE.md`
  - 2026-12-04：verify 24/0/0；`kuul-reviewer` PASS（7 条非阻塞，已修 Docker 端口只发布到本机 + TLS 指引、TLS 端口拒绝明文 HTTP 的测试、T137 改回未完成、补 T137a、STATE 更新）；analyze：1 CRITICAL（宪章第 106 行与 `MemoryTools` 所在模块；用户决定搬进 `kuul-tool`，已完成）、2 HIGH（Kimi 真实冒烟、4 小时压测未跑）、其余 MEDIUM / LOW 见 STATE。

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)** → **Foundational (Phase 2)** → **US-1** → **US-2** → (**US-3** ∥ **US-4**) → **US-5** → **Polish**
- 与 spec 一致：顺序只反映依赖，不代表重要性；五个 Story 全部是发布条件。

### User Story Dependencies

| Story | 依赖 | 依赖原因 |
|---|---|---|
| US-1 | Foundational | 领域模型、`ProviderService` 接口 |
| US-2 | US-1 | 循环要调 Provider；`ConfigLoader` |
| US-3 | US-2 | `ToolExecutor`、`PromptBuilder` 的记忆槽 |
| US-4 | US-2 | `ToolExecutor`、`PolicyGuardImpl`、`SandboxCheckerImpl` 骨架 |
| US-5 | US-1 ~ US-4 | 持久化替换内存实现；REST 暴露全部能力 |

US-3 与 US-4 的共享文件：`PromptBuilder.java`（T077 vs T095 改的是 `ContextLoader.java`，不冲突）、`KuulConfiguration.java`（T078 vs T101，合并时注意）。

### Within Each User Story

- 测试先写并失败 → 模型 / 端口 → 服务 → 接入（boot 组装、CLI / REST）→ E2E Demo
- `KuulConfiguration.java` 的组装任务（T037、T069、T078、T101、T117）总在该 Story 的实现之后
- Story 结束：全量 `verify.sh` → `kuul-reviewer` → Demo → 更新 `STATE.md` → 由人决定提交并打 tag `us-N`

### Parallel Opportunities

- Phase 1：T003–T007 并行
- Phase 2：T008–T014、T016–T022 并行（不同文件）
- US-1：测试 T024–T028 并行；T029、T030、T032、T033 并行
- US-2：测试 T039–T048 并行；T049、T051、T054、T056–T058、T060、T064、T065 并行
- US-3 与 US-4 可由两个 Agent / 开发者并行推进
- US-5：测试 T104–T111 并行；存储、Web、CLI 三条线（T112–T116 / T118–T124 / T126–T127）互不依赖

---

## Parallel Example: User Story 2

```bash
# 先并行写测试（全部应失败）
Task: "ToolExecutorTest in kuul-core/src/test/java/io/kuul/core/tool/ToolExecutorTest.java"
Task: "ReActLoopTest in kuul-core/src/test/java/io/kuul/core/engine/ReActLoopTest.java"
Task: "RedactorTest + JsonlAuditSinkTest in kuul-governance/src/test/java/io/kuul/governance/audit/"
Task: "ProfileLoaderTest in kuul-governance/src/test/java/io/kuul/governance/profile/ProfileLoaderTest.java"

# 再并行实现互不依赖的部件
Task: "ToolOutputFence in kuul-core/src/main/java/io/kuul/core/engine/ToolOutputFence.java"
Task: "Redactor + JsonlAuditSink in kuul-governance/src/main/java/io/kuul/governance/audit/"
Task: "PolicyGuardImpl in kuul-governance/src/main/java/io/kuul/governance/policy/PolicyGuardImpl.java"
Task: "CliChannel in kuul-channel/src/main/java/io/kuul/channel/CliChannel.java"
```

---

## Implementation Strategy

### 最小可演示（MVP）

US-1 的 Demo 0（按名称对接模型）只证明 Provider 层可用、还不能对话；面向用户的最小可演示单元是 **Setup + Foundational + US-1 + US-2**（Demo 1：查天气写日报，治理从第一个 Demo 起就存在）。完成后停下来验证、由人决定打 tag `us-1`、`us-2`。

### Incremental Delivery

1. Setup + Foundational → 基础就绪
2. US-1 → 契约测试 + Demo 0 + 冒烟 → tag `us-1`
3. US-2 → Demo 1 → tag `us-2`
4. US-3 ∥ US-4 → Demo 2、Demo 3 → tag `us-3`、`us-4`
5. US-5 → Demo 4、Demo 5、压测报告 → tag `us-5`
6. Polish → 发布

每个 Story 用 `/story-loop US-N` 推进；开工前读 `docs/loop/STATE.md`、`spec.md`、`plan.md` 和最近代码。

---

## Notes

- [P] = 不同文件、无未完成依赖
- 每个 task 改 1–2 个文件；超出就拆
- 测试先失败再实现；每个 task 结束跑 `scripts/verify.sh --fast`
- 不得为变绿放宽测试或守卫；不得在核心阶段实现扩展功能（只留 §13.3 扩展点）
- 写 Boot 4 / Spring AI 2.0.3 / MCP SDK 2.2.0 API 前先读本机 Maven 仓库里的 sources jar
- 提交、打 tag、push、开 PR 都要等用户明确同意
