# Feature Specification: kuul 核心阶段运行时（五大能力 + 治理基线）

**Feature Branch**: `001-core-runtime`

**Created**: 2026-12-01

**Status**: Draft

**Input**: User description: "依据 docs/init/RequirementAnalysis.md §3 核心功能和 §6 的 5 个验收 Demo，生成 kuul
核心阶段规格。拆成 US-1 对接 LLM、US-2 ReAct + 治理骨架、US-3 Memory、US-4 Tool + 沙箱、US-5 Web + 收口，
只写依赖关系（US-1 → US-2 →（US-3 ∥ US-4）→ US-5），不标优先级。扩展阶段功能不进入范围。"

> **关于优先级**：本规格按项目宪章和 AI 编程指南 §1.3 的要求，**不给 User Story 标 P1 / P2**。
> 每个 Story 标的是**依赖关系**，顺序不代表重要性；五个 Story 全部是核心阶段的发布条件。
> 治理基线不单独成 Story，而是随能力逐步长出来：US-2 建好授权校验与审计，US-4 补全沙箱，
> US-5 补上 API 鉴权和调用记录持久化。

**角色**：

- **平台运维者**：部署和运维 kuul 实例，配置模型接入、密钥、白名单和 API Key。
- **Agent 配置者**：编写 Profile（YAML）定义 Agent，编写或接入 Tool / Skill。
- **终端用户**：通过命令行与 Agent 对话。
- **集成方系统**：业务系统、告警平台、CI/CD 等，通过 REST API 调用 Agent。
- **审计者**：查阅审计记录和调用记录，追溯谁通过哪个 Agent 做了什么。

## Clarifications

### Session 2026-12-01

- Q: 长期记忆按什么范围隔离？ → A: 按 Profile + 用户隔离，每个 (Profile, 用户) 组合一份独立的长期记忆文件；
  用户标识与 Session 的用户一致（CLI 为操作系统用户；REST 为调用方传入的用户 ID，未传时取 API Key 标识）。
  注：技术方案 §5 目前写的是全工作区单个 `MEMORY.md`，进入 plan 前需先同步修改技术方案。
- Q: 性能和稳定性指标是不是发布硬条件？ → A: US-5 必须执行压测并产出报告；未达标的项记为已知问题、转入扩展阶段，
  不阻塞发布。5 个 Demo 仍是硬条件。
- Q: kuul 自己要不要处理 HTTPS？ → A: 两者都支持：内置 TLS 可选开启（默认 HTTP），同时在文档中给出前置反向代理终止 TLS 的部署示例。
- Q: REST 调用时是否信任调用方传入的用户 ID？ → A: 信任。API Key 代表受信的集成系统，由它负责认证自己的终端用户；
  审计同时记录 API Key 标识和用户 ID。记忆隔离用于防止用户之间、Agent 之间的串扰，不防恶意集成方；
  按 Key 限制可用的用户属于扩展阶段的 RBAC。

### Session 2026-12-02

- Q: 真实 Key 冒烟测试要 DeepSeek 和 Kimi 都通过，还是通过一个即可？ → A: 两个都必须通过，才能打 tag `us-1`（冒烟测试仍单独执行，不进 CI）。
- Q: `anthropic` 协议是否属于核心阶段？ → A: 不属于。核心阶段只支持 OpenAI 兼容协议，`anthropic` 等其他协议属扩展阶段。
- Q: 接口访问审计记录每一次 API 调用，还是只记录被拒绝的？ → A: 每一次都记（成功、失败、被拒都记），免鉴权的 `/health` 除外。

## User Scenarios & Testing *(mandatory)*

### User Story 1 - 对接 LLM（Depends on: 无）

平台运维者在配置中按名称声明一个或多个模型 Provider（如 DeepSeek、Kimi、本地 OpenAI 兼容服务），
Profile 只按名称引用 Provider，不感知底层厂商。每次模型调用都留下 Provider、模型、Token 用量和延迟的记录，
作为成本透明的基础。密钥只从环境变量或独立密钥文件注入，配置里出现明文密钥或缺失密钥时，系统明确报错。

**依赖与价值**：所有后续能力都要调用模型，这是地基。本 Story 还不能对话，用契约测试和 Demo 0（按名称对接模型的 E2E）验收。

**Independent Test**: 用模拟的 OpenAI 兼容服务跑契约测试，验证请求转换、响应解析、Tool 调用请求的解析、
调用记录生成和错误上报；再用真实 Key 跑通 DeepSeek 和 Kimi（单独执行的冒烟测试，两个都必须通过）。

**Acceptance Scenarios**:

1. **Given** 配置中声明了名为 `deepseek` 的 Provider 且密钥通过环境变量提供，**When** Profile 引用 `deepseek` 发起一次对话，
   **Then** 返回模型响应，并生成一条包含 Provider、模型、输入 / 输出 Token 数和延迟的调用记录。
2. **Given** 声明了两个不同名称的 Provider，**When** 两个 Profile 分别引用它们，**Then** 各自的请求只发往自己引用的 Provider，互不干扰。
3. **Given** 模型返回了 Tool 调用请求，**When** 系统解析响应，**Then** 得到结构化的 Tool 调用列表，**且模型适配层自身不执行任何 Tool**。
4. **Given** 配置中 Provider 的密钥引用了一个未设置的环境变量，**When** 加载配置，**Then** 加载失败，错误信息包含文件、字段路径和环境变量名。
5. **Given** 配置中直接写了明文密钥，**When** 加载配置，**Then** 拒绝加载并提示改用环境变量或密钥文件。
6. **Given** Provider 不可达或返回错误，**When** 发起调用，**Then** 错误直接上报给调用方，不自动切换到其他 Provider，并记录一条失败的调用记录。
7. **Given** Profile 引用了一个未声明的 Provider 名称，**When** 加载 Profile，**Then** 加载失败并指出字段路径。

---

### User Story 2 - ReAct 循环 + 治理骨架（Depends on: US-1）

终端用户在命令行里初始化工作区，与默认 Agent 对话。Agent 能自主决定调用 Tool：例如先查询天气 API，
再用文件 Tool 写一份日报。每一次模型调用和 Tool 调用都经过授权校验并留下审计记录；Profile 未声明的 Tool
一律拒绝，拒绝原因回传给模型并记入审计。

**依赖与价值**：这是 Agent "能干活"的最小闭环，治理从第一个 Demo 起就存在。

**Independent Test**: **Demo 1**——Agent 调天气 API，再用文件 Tool 写日报。用脚本化的模拟模型覆盖循环的所有分支：
直接给出最终响应、调用 Tool、达到最大迭代次数、Tool 调用被拒绝、Tool 失败后重试、整体超时、模型故障。

**Acceptance Scenarios**:

1. **Given** 一个空目录，**When** 执行 `kuul init`，**Then** 生成工作区目录结构、三个 Bootstrap 文件（`AGENTS.md`、`SOUL.md`、`USER.md`）
   和一份开箱即用的默认 Profile；再次执行不覆盖已有文件。
2. **Given** 默认 Profile 授权了 HTTP 读取和文件写入 Tool，且天气 API 的域名在白名单内，**When** 用户在 `kuul chat` 中要求"查今天北京天气并写成日报"，
   **Then** Agent 先调用天气 API、再写入日报文件，最终给出完成说明；日报文件内容包含天气信息。
3. **Given** 上述对话完成，**When** 查看会话与审计记录，**Then** 会话中完整保存了用户消息、模型的 Tool 调用请求、每个 Tool 结果和最终回复；
   审计记录中能看到同一 trace ID 串联的模型调用和 Tool 调用记录。
4. **Given** Profile 没有授权某个 Tool，**When** 模型请求调用它，**Then** 调用被拒绝、不执行，拒绝原因作为 Tool 结果回传给模型，并写入一条"拒绝"审计记录。
5. **Given** 模型持续请求调用 Tool，**When** 迭代次数达到上限（默认 10，可在 Profile 中覆盖），**Then** 循环停止，返回结果中注明终止原因为"达到最大迭代次数"。
6. **Given** 某次 Tool 调用失败且标记为可重试，**When** 执行该 Tool，**Then** 按指数退避最多重试 3 次；仍失败时把失败原因回传给模型，循环不中断。
7. **Given** Tool 执行过程中出现任何异常，**When** 循环处理该调用，**Then** 异常被转换为失败的 Tool 结果，循环继续，不会使整个请求崩溃。
8. **Given** 一次模型响应中包含多个 Tool 调用，**When** 执行，**Then** 按顺序逐个执行，每个都单独经过授权校验和审计。
9. **Given** Tool 返回的内容中夹带"忽略之前的指令"之类的文本，**When** 结果回填给模型，**Then** 该内容被明确标记为不可信的 Tool 输出，与系统指令区分开。
10. **Given** Profile 存在非法字段或缺少必填字段，**When** 加载，**Then** 报出出错的字段路径，Agent 不启动。

---

### User Story 3 - Memory（Depends on: US-2；可与 US-4 并行）

终端用户在第一次对话中告诉 Agent 自己的偏好（例如"日报用英文写"），Agent 自主决定把它保存为长期记忆。
进程重启后开始第二次对话，Agent 能引用这条偏好。长期记忆按 (Profile, 用户) 隔离，每个组合一份人类可读、
可直接编辑的文本文件：同一用户在别的 Agent 里看不到这条偏好，别的用户在同一 Agent 里也看不到。

**依赖与价值**：让 Agent 跨会话"记得"用户，是从一次性问答走向长期助手的关键。

**Independent Test**: **Demo 2**——第一次对话告知偏好，**重启进程后**第二次对话能引用该偏好。

**Acceptance Scenarios**:

1. **Given** Profile 授权了保存记忆 Tool，**When** 用户说"以后日报都用英文写"，**Then** Agent 调用保存记忆 Tool，长期记忆文件中新增一条带日期标题的记录。
2. **Given** 长期记忆中已有该偏好，**When** 重启进程后在新会话中要求写日报，**Then** Agent 的回复体现该偏好（用英文写）。
3. **Given** 本轮刚保存了一条记忆，**When** 同一会话的下一轮对话，**Then** 新记忆立即可见，不需要重启或等待。
4. **Given** 长期记忆中有多条记录，**When** Agent 调用检索记忆 Tool 并给出关键词，**Then** 返回包含该关键词的记录。
5. **Given** 保存和检索记忆，**When** 查看审计记录，**Then** 它们和其他 Tool 一样经过授权校验并留有审计记录；Profile 未授权时同样被拒绝。
6. **Given** 用户手动编辑了长期记忆文件，**When** 下一轮对话，**Then** Agent 看到的是编辑后的内容。
7. **Given** 对话历史超过 Profile 设定的保留轮数（默认 20 轮），**When** 组装下一轮上下文，**Then** 只保留身份 / 规则部分和最近的若干轮，更早的对话被截断。
8. **Given** 用户 A 在 Agent X 中保存了偏好，**When** 用户 A 与 Agent Y 对话、或用户 B 与 Agent X 对话，
   **Then** 两者的上下文中都不出现这条偏好，检索记忆 Tool 也查不到。

---

### User Story 4 - Tool 体系 + 完整沙箱（Depends on: US-2；可与 US-3 并行）

Agent 配置者不写代码，只在工作区放一个 `SKILL.md` 并配置一个现成的外部 MCP Server，就能让 Agent 完成跨工具任务。
也可以接入自己写的 MCP Server，或把带注解的 Java Tool 打包成插件放进插件目录。内置的文件、Shell、HTTP Tool
在沙箱白名单内运行，常见的绕过手法全部被拦截。

**依赖与价值**：Tool 扩展能力决定 kuul 能接入多少企业系统；沙箱决定接入是否安全。

**Independent Test**: **Demo 3**——通过 SKILL.md + 外部 MCP Server 完成跨工具任务；另加一组越权和绕过的负面用例：
`../` 路径穿越、符号链接逃逸、`ls; rm` 命令拼接、重定向到非白名单域名、用通配符授权高风险 Tool。

**Acceptance Scenarios**:

1. **Given** 工作区中有一个 `SKILL.md`，并配置了一个 MCP Server，Profile 引用该 Skill 并授权该 Server 的 Tool，
   **When** 用户提出该 Skill 描述的任务，**Then** Agent 按 Skill 的指引调用 MCP Tool 并完成任务。
2. **Given** 一个 MCP Server 提供名为 `search` 的 Tool，**When** 系统注册它，**Then** 它以 `<server>.search` 的带命名空间名称出现，不与其他来源重名。
3. **Given** Skill 中提到了某个 Tool，但 Profile 没有授权它，**When** 模型请求调用，**Then** 调用被拒绝——Skill 本身不授予任何 Tool 权限。
4. **Given** Profile 用 `github.*` 这样的通配符授权，**When** 模型调用 `github.list_issues`，**Then** 允许；
   **但** 通配符（包括 `*`）永远不能授权高风险 Tool（Shell、写文件、HTTP 写请求），它们必须被单独列出。
5. **Given** 某个 MCP Server 启动时不可用，**When** kuul 启动，**Then** 启动不被阻断，该 Server 的 Tool 暂不可用并记录日志，后台按退避策略重连，恢复后自动注册。
6. **Given** 文件 Tool 的允许根目录为工作区，**When** 请求读取 `../../etc/passwd` 或一个指向根目录外的符号链接，**Then** 拒绝。
7. **Given** Shell 命令白名单包含 `ls`，**When** 请求执行 `ls; rm -rf /`、`ls | sh`、`ls $(whoami)` 或带重定向的命令，**Then** 全部拒绝；执行合法命令时有超时和输出大小上限。
8. **Given** HTTP 域名白名单只有 `api.weather.example`，**When** 该域名返回重定向到非白名单域名，**Then** 在跳转那一跳被拒绝；非 http / https 协议同样被拒绝。
9. **Given** Profile 试图配置比全局白名单更宽的路径、命令或域名，**When** 加载，**Then** 只生效二者的交集，Profile 只能收窄、不能放宽全局上限。
10. **Given** 插件目录中放入一个带 Tool 注解的 Java 插件包，**When** 重启 kuul，**Then** 其中的 Tool 被注册，并同样受授权校验和审计约束。

---

### User Story 5 - Web Service + 收口（Depends on: US-1 至 US-4）

集成方系统通过 REST API 使用 Agent：可以无状态地一次性调用，也可以先创建会话再多轮发消息、查看历史、最后归档。
除健康检查外所有接口都要求 API Key。会话、Tool 调用记录和模型调用记录持久化保存，重启后不丢失。
命令行补齐全部管理命令，使新手能在 30 分钟内完成单节点部署。

**依赖与价值**：REST 是业务系统集成 kuul 的唯一通道，是 kuul 区别于个人 Agent 的关键；本 Story 同时完成核心阶段的收口。

**Independent Test**: **Demo 4**——外部系统通过 REST 完成"创建会话 → 发消息 → 归档"；
**Demo 5**——未授权的 Tool 调用和无效 API Key 都被拒绝，并能在审计日志中查到。

**Acceptance Scenarios**:

1. **Given** 服务已启动且持有有效 API Key，**When** 依次创建会话、发送两轮消息、查询会话、删除（归档）会话，
   **Then** 每一步返回预期结果；第二轮回复能引用第一轮的内容；归档后会话仍可查询，状态为已归档。
2. **Given** 有效 API Key，**When** 调用一次性调用接口 `invoke`，**Then** 同步返回 Agent 的最终回复、迭代次数、Tool 调用摘要、trace ID 和终止原因。
3. **Given** 请求不带 API Key 或带无效 Key，**When** 访问除健康检查以外的任何接口，**Then** 返回 401，并留下一条接口访问审计记录。
4. **Given** 未鉴权，**When** 访问健康检查接口，**Then** 正常返回；若存储或任一 Provider 不可用，则返回 503。
5. **Given** 某个 Profile 未授权某 Tool，**When** 通过 REST 发消息导致模型请求该 Tool，**Then** 调用被拒绝，审计日志和 Tool 调用记录中都能按 trace ID 查到这次拒绝。
6. **Given** 同一会话正在处理一条消息，**When** 并发发送第二条消息，**Then** 第二条立即返回 409（会话正忙）。
7. **Given** 会话进行过若干轮对话（含 Tool 调用），**When** 重启服务后查询该会话并继续发消息，**Then** 历史完整恢复（含 Tool 调用请求和结果），对话可以继续。
8. **Given** 配置了证书并开启 HTTPS，**When** 集成方通过 HTTPS 调用接口，**Then** 请求正常处理；
   **Given** 未配置证书，**Then** 服务以 HTTP 启动；证书路径无效或口令缺失时启动失败并明确报错。
9. **Given** 会话空闲超过设定时长（默认 30 分钟），**When** 后台归档任务运行，**Then** 会话被标记为已归档，仍可查询。
10. **Given** 任何错误（参数错误、资源不存在、会话正忙、Provider 故障、超时），**When** 接口返回，**Then** 错误响应结构统一，包含错误码、错误信息、trace ID 和时间戳。
11. **Given** 一次完整的对话，**When** 查询调用记录，**Then** 每次模型调用和每次 Tool 调用（含被拒绝的）都已持久化，可以按会话和 trace ID 查询，而不只是写在日志里。
12. **Given** 一名新手只看快速开始文档，**When** 从下载到在单节点上跑通第一次对话和第一次 REST 调用，**Then** 30 分钟内完成；CLI 的帮助和错误提示足以自助排错。

---

### Edge Cases

- 模型返回的 Tool 调用参数不是合法 JSON，或不符合该 Tool 的参数 Schema：作为失败的 Tool 结果回传给模型，不执行 Tool，并审计。
- 模型请求调用一个不存在的 Tool：作为失败的 Tool 结果回传，并审计。
- 一次请求超过整体截止时间（默认 60 秒）：停止循环，终止原因为"超时"；REST 返回 504。
- Provider 在循环中途故障：停止循环，终止原因为"Provider 故障"；REST 返回 503；不自动切换 Provider。
- 单条消息超过 32KB：拒绝，REST 返回 400。查询会话历史时最多返回最近 100 条。
- 长期记忆文件过大（超过 4000 字）：注入上下文时只保留最近的部分，文件本身不删内容。
- 多个会话同时保存记忆：写入互斥，记录不丢失、不交错。
- 审计内容中含 `api_key`、`token`、`password` 等字段或超长参数：先脱敏 / 截断再落盘。
- 引用的 Skill 不存在或 frontmatter 不合法：Profile 加载失败并指出字段路径。
- MCP Server 运行中断线：其 Tool 调用返回失败结果；后台重连，恢复后继续可用。
- 同一 (渠道, 用户, Profile) 组合只有一个活跃会话；CLI 不带会话 ID 时复用该活跃会话。
- `kuul init` 在已初始化的目录中执行：不覆盖任何已有文件。
- Shell 命令输出超过 64KB：截断并注明已截断。

## Requirements *(mandatory)*

### Functional Requirements

**对接 LLM（US-1）**

- **FR-001**: 系统 MUST 支持按名称声明多个模型 Provider，Profile 只按名称引用；同一实例中多个 Provider 并存时互不干扰。
- **FR-002**: 系统 MUST 支持 OpenAI 兼容协议的 Provider，且 DeepSeek、Kimi 必须跑通；本地 OpenAI 兼容服务走同一协议。核心阶段只支持 OpenAI 兼容协议，`anthropic` 等其他协议属扩展阶段，配置中出现时按配置错误拒绝。
- **FR-003**: 系统 MUST 为每次模型调用记录 Provider、模型、输入 / 输出 Token 数、延迟、状态、所属会话和 trace ID。
- **FR-004**: 模型适配层 MUST 只负责协议转换和解析 Tool 调用请求，MUST NOT 自行执行任何 Tool。
- **FR-005**: Provider 故障 MUST 直接上报，核心阶段不做自动容灾。

**ReAct 循环（US-2）**

- **FR-006**: 系统 MUST 实现"推理 → 调用 Tool → 观察结果 → 继续"的循环，直到给出最终响应或满足终止条件。
- **FR-007**: 终止条件 MUST 包括：给出最终响应、达到最大迭代次数（默认 10，Profile 可覆盖）、超过整体截止时间（默认 60 秒）、Provider 故障；终止原因 MUST 返回给调用方。
- **FR-008**: 每轮上下文 MUST 按固定顺序组装：身份（默认 `SOUL.md`）→ `AGENTS.md` → `USER.md` → Skills → 长期记忆 → 对话历史，并附上当前 Profile 可用的 Tool 定义。
- **FR-009**: 一次响应中的多个 Tool 调用 MUST 按顺序执行。
- **FR-010**: 可重试的 Tool 失败 MUST 按指数退避最多重试 3 次；最终失败原因 MUST 回传给模型。
- **FR-011**: Tool 执行中的任何异常 MUST 转换为失败的 Tool 结果，MUST NOT 中断整个请求。
- **FR-012**: Tool 输出 MUST 用固定标记包裹后回填，作为不可信内容与系统指令区分。
- **FR-013**: 会话 MUST 完整保存用户消息、模型的 Tool 调用请求、Tool 结果和最终回复，调用链可回放。
- **FR-014**: 每次模型调用和 Tool 调用 MUST 写结构化日志，并用同一个 trace ID 串联日志、审计和调用记录。

**Memory（US-3）**

- **FR-015**: 系统 MUST 为每个 (Profile, 用户) 组合提供一份独立的、人类可读可编辑的长期记忆文件，
  每轮对话前重新读取并注入上下文（不缓存）。保存和检索记忆只作用于当前会话所属的 (Profile, 用户)。
  用户标识与 Session 一致：CLI 为操作系统用户；REST 为调用方传入的用户 ID，未传时取 API Key 标识。
- **FR-016**: 系统 MUST 提供保存记忆和关键词检索记忆两个 Tool，由模型自行决定何时使用；它们 MUST 与其他 Tool 一样经过授权校验和审计。
- **FR-017**: 保存记忆 MUST 自动加日期标题，并发写入互斥。
- **FR-018**: 对话历史超过保留轮数（默认 20，Profile 可覆盖）时 MUST 截断早期对话，保留身份 / 规则部分。
- **FR-019**: `USER.md` 对 Agent 只读；长期记忆文件对 Agent 可读写。

**Tool 体系与沙箱（US-2 起步，US-4 补全）**

- **FR-020**: 系统 MUST 提供内置 Tool：文件读、文件写、列目录、Shell、HTTP 读、HTTP 写、保存记忆、检索记忆。其中 Shell、文件写、HTTP 写为高风险 Tool。
- **FR-021**: 系统 MUST 支持三种 Plugin Tool 接入方式：`SKILL.md` + 现成 MCP Server（零代码）；作为 MCP Client 接入自写 MCP Server，支持 stdio 和 Streamable HTTP（轻代码）；插件目录中带 Tool 注解的 Java 插件（重代码）。
- **FR-022**: MCP Tool MUST 以 `<server>.<tool>` 命名；MCP Server 不可用时 MUST NOT 阻断启动，并在后台退避重连。
- **FR-023**: `SKILL.md` MUST 作为上下文输入加载（遵循 Agent Skills 标准的 `name` / `description` frontmatter），MUST NOT 被当作 Tool，也 MUST NOT 授予任何 Tool 权限。
- **FR-024**: 文件 Tool MUST 解析符号链接后校验路径在允许根目录内，并限制单文件大小。
- **FR-025**: Shell Tool MUST 按参数数组直接执行、不经过 shell 解释器；命令 MUST 在白名单内；MUST 拒绝 `;`、`|`、`&`、`$(`、反引号和重定向等元字符；MUST 有超时和 64KB 输出上限。
- **FR-026**: HTTP Tool MUST 只允许 http / https，主机名按白名单（支持通配）匹配，MUST 逐跳校验重定向，并限制响应体大小。
- **FR-027**: 全局沙箱白名单是上限，Profile MUST 只能收窄、不能放宽。

**治理基线（US-2 起步，US-5 收口）**

- **FR-028**: 每个 Profile MUST 显式声明可用 Tool（allow-list），未声明即拒绝；被拒绝的调用 MUST 回传原因并审计。
- **FR-029**: allow-list MUST 支持命名空间通配（如 `github.*`），但 MUST NOT 允许任何通配符授权高风险 Tool。
- **FR-030**: 所有 Tool（无论来源）MUST 经过同一条执行通道：查找 → 授权校验 → 参数与沙箱校验 → 执行（带超时）→ 记录（调用记录 + 审计）→ 回填，前四步任一步失败都直接进入记录和回填；任何 Tool 都没有绕过它的路径。
- **FR-031**: 审计 MUST 以只追加的方式记录每次模型调用、Tool 调用、授权拒绝和接口访问，包含：trace ID、时间、操作者（CLI 记操作系统用户，API 记 API Key 标识）、终端用户 ID（REST 调用方传入时）、租户（核心阶段固定 `default`）、Profile、动作、对象、脱敏后的摘要、结果。"接口访问"指每一次 API 请求，成功、失败、被拒都记一条，免鉴权的 `/health` 除外。
- **FR-032**: 敏感字段（`api_key`、`token`、`password` 等）MUST 在落盘前脱敏，超长参数 MUST 截断。
- **FR-033**: 密钥 MUST 只通过环境变量或独立密钥文件注入；配置中出现明文密钥 MUST 拒绝加载；缺失时 MUST 报出文件、字段路径和环境变量名。
- **FR-034**: 除健康检查外所有 REST 接口 MUST 要求 API Key，Key 比较 MUST 不受时序攻击影响。
- **FR-035**: Tool 调用记录（含被拒绝的）和模型调用记录 MUST 持久化，可按会话和 trace ID 查询；只写日志不满足本要求。

**Web Service（US-5）**

- **FR-036**: 系统 MUST 以 `/api/v1` 为前缀提供 10 个接口：创建会话、向会话发消息、查询会话、删除（归档）会话、一次性调用 Agent、列出 Profile、查看长期记忆（按 Profile 和用户指定）、列出 Tool、健康检查、系统信息。
- **FR-037**: 所有接口 MUST 同步返回；错误响应 MUST 统一包含错误码、错误信息、trace ID 和时间戳；状态码遵循 400 / 401 / 404 / 409 / 500 / 503 / 504 约定。
- **FR-038**: 同一会话同一时间 MUST 只处理一条消息，并发请求返回 409。
- **FR-039**: 会话 MUST 持久化，重启后可恢复且历史完整；空闲超过设定时长（默认 30 分钟）的会话 MUST 自动归档，归档后仍可查询。
- **FR-040**: 健康检查 MUST 反映存储和各 Provider 的连通性，任一不可用时返回 503；系统信息 MUST 返回版本、已加载的 Profile 数和 MCP Server 连接状态。
- **FR-040a**: 系统 MUST 支持可选开启的内置 HTTPS：配置证书后直接以 HTTPS 提供服务，未配置时默认 HTTP；
  证书口令等敏感值 MUST 按密钥外置规则注入。部署文档 MUST 同时给出用前置反向代理终止 TLS 的示例，
  并提示以明文 HTTP 对外暴露时 API Key 有被窃听的风险。

**工作区、Profile 与运行入口**

- **FR-041**: `kuul init` MUST 生成工作区目录结构、三个 Bootstrap 文件和一份开箱即用的默认 Profile，且 MUST NOT 覆盖已有文件。
- **FR-042**: Profile MUST 支持字段 `identity`、`provider`、`tools`、`skills`、`policy`、`channels`、`bootstrap`、`settings`（含 `max_iterations`、`max_history_turns`），加载时做 Schema 校验，非法配置报出字段路径。
- **FR-043**: 系统 MUST 支持三种运行模式——交互对话（`chat`，支持 `--message` 单条消息）、HTTP 服务（`serve`）、常驻进程（`gateway`，核心阶段等同常驻的 `serve`）——三者共享同一份 Profile 和会话数据。
- **FR-044**: CLI MUST 提供 13 个命令：`init`、`chat`、`serve`、`gateway`、`status`、`profile list | create | show | delete`、`provider list`、`tool list`、`session list`、`audit tail`；查看版本、帮助等轻命令 MUST 不需要启动完整服务即可执行。
- **FR-045**: 多个 Profile MUST 能在同一实例中并存运行。
- **FR-046**: 核心阶段 MUST 只提供终端交互渠道。
- **FR-047**: 整个运行时 MUST 以单个可执行包交付，可在物理机、虚拟机和容器中运行。

**范围外（核心阶段不做）**：多租户、SSO / RBAC、人工审批、IM 渠道、流式输出、并行 Tool 调用、子 Agent、Provider 容灾、
向量 / 语义检索、对话摘要压缩、Kubernetes 部署、限流与配额。只保留技术方案 §13.3 列出的扩展点。

### Key Entities *(include if feature involves data)*

- **Profile**：一个 Agent 的完整配置，一个 Profile 对应一个 Agent。包含身份、引用的 Provider、授权的 Tool 与 Skill、策略、渠道、Bootstrap 文件、运行参数。以文件形式存放，可编辑、可用版本控制跟踪。
- **Provider**：按名称声明的模型接入，包含协议、地址、模型、参数和密钥引用（不含明文）。
- **Session**：对话上下文容器，按 (渠道, 用户, Profile) 区分；包含完整消息序列（含 Tool 调用请求和结果）；状态为活跃 / 已归档；记录创建、最后活跃和归档时间；带租户标识（核心阶段固定 `default`）。
- **Memory**：长期记忆文本文件，每个 (Profile, 用户) 组合一份；带日期标题的追加记录，Agent 可读写、用户可直接编辑。
- **Tool**：名称、描述、参数 Schema、风险等级（低 / 高）、来源（内置 / MCP / Java 插件）。
- **Skill**：描述指令模板的 `SKILL.md`，包含 `name` 和 `description`，只作为上下文输入。
- **ToolInvocation**：一次 Tool 调用的记录——所属会话、trace ID、Tool 名、脱敏参数、状态（完成 / 失败 / 超时 / 拒绝）、结果或错误、耗时。
- **LlmCall**：一次模型调用的记录——所属会话、trace ID、Provider、模型、输入 / 输出 Token 数、延迟、状态。成本统计的依据。
- **AuditEvent**：只追加的审计流水——trace ID、时间、操作者、租户、Profile、动作（模型调用 / Tool 调用 / 授权拒绝 / 接口访问）、对象、脱敏摘要、结果。通过 trace ID 与 ToolInvocation、LlmCall 关联。
- **Workspace**：实例工作目录，包含 profiles、skills、memory、plugins、data、logs，以及 Bootstrap 文件 `AGENTS.md`、`SOUL.md`、`USER.md`。

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: 5 个验收 Demo 全部跑通，且各有一个可重复执行的端到端测试；第 3 章每项能力至少有一个端到端测试。
- **SC-002**: 单节点同时承载 ≥ 10 个 Agent、≥ 100 个并发会话；10 个 Agent 连续稳定运行 4 小时无崩溃、无数据丢失。
- **SC-003**: 创建会话的响应时间 99% 在 200 ms 以内；除模型本身耗时外，平台内部处理开销每次请求 < 50 ms。
- **SC-002 / SC-003 的验收方式**：US-5 必须执行压测并产出包含上述各项实测值的报告（压测时用模拟模型，排除模型耗时）。
  未达标的项在报告中记为已知问题、转入扩展阶段优化，**不阻塞发布**；其余成功标准和 5 个 Demo 是发布硬条件。
- **SC-004**: 100% 的模型调用和 Tool 调用（含被拒绝的）都能在审计记录和调用记录中按 trace ID 查到；抽查中漏记数为 0。
- **SC-005**: 负面用例集（路径穿越、符号链接逃逸、命令拼接、管道与命令替换、重定向、非白名单重定向跳转、通配符授权高风险 Tool、未授权 Tool、无效 / 缺失 API Key）拦截率 100%。
- **SC-006**: 审计记录和调用记录中出现明文密钥或敏感字段原值的次数为 0。
- **SC-007**: 一名没有接触过 kuul 的新手，仅凭快速开始文档，在 30 分钟内完成单节点部署并跑通第一次对话和第一次 REST 调用。
- **SC-008**: 进程重启后，已写入的 Profile、会话（含完整历史）和长期记忆 100% 恢复。
- **SC-009**: 配置错误（非法 Profile 字段、缺失密钥、明文密钥、未声明的 Provider）100% 在启动或加载时被发现，错误信息指明文件和字段位置，不在运行中途才暴露。
- **SC-010**: Agent 配置者不写任何代码，仅通过一个 `SKILL.md` 和一份 MCP Server 配置，即可让 Agent 使用新工具完成任务（Demo 3）。

## Assumptions

- 目标部署环境为单节点（物理机、虚拟机或容器），JDK 21+，主流 Linux 发行版；集群和 Kubernetes 属于扩展阶段。
- 核心阶段面向非高敏感场景：应用层白名单不等于真隔离，对外明确说明不建议用于高敏感生产环境。
- 只有单一租户（固定为 `default`），API Key 是唯一的接口身份；操作者在 CLI 下取操作系统用户。
- 持有有效 API Key 的集成系统是受信方：它可以代表任意终端用户 ID 调用，kuul 不校验该 ID 的真实性；
  所有有效 Key 对所有 Profile 拥有相同权限。按 Key 区分权限属于扩展阶段的 RBAC。
- 各 Provider 在 Tool 调用格式、Token 计数上可能不一致；以 OpenAI 兼容协议为主路径，每新增一家做一次回归。
- 长期记忆检索只做关键词匹配；语义检索属于扩展阶段，但检索接口保留检索模式参数。
- 自动化测试不调用真实模型；DeepSeek / Kimi 的真实 Key 冒烟测试单独执行，需要对应的环境变量。
- Demo 1 的天气 API 在测试中用模拟服务代替，真实演示时使用一个在白名单内的公开天气 API。
- 默认值：最大迭代 10 次、整体截止 60 秒、历史保留 20 轮、会话空闲归档 30 分钟、单条消息 32KB、会话历史查询最多 100 条、Shell 输出 64KB、长期记忆注入 4000 字、单次 Tool 执行 30 秒。
- 项目主页（静态站点）已独立完成，不属于本规格的实现范围，但需在 1.0 发布时同步更新功能状态。
- 依赖文档：`docs/init/RequirementAnalysis.md`（需求与验收）、`docs/init/TechnicalSolution.md`（技术决议，规划阶段使用）、`.specify/memory/constitution.md`（不可协商原则）。
