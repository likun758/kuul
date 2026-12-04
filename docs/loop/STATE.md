# kuul 开发状态

> 循环的持久化状态：**Agent 会忘，仓库记得**。每一轮循环开工时先读这份文件，收工时更新它。
>
> 只记录无法从代码和 git 历史推出来的东西：进度、在途工作、已拍板的决策、待人决定的问题、踩过的坑。规则见 [LoopEngineering.md](LoopEngineering.md) §4。

**最后更新**：2026-12-04 · **当前阶段**：Phase 8（Polish）代码与文档完成，分支 `001-core-runtime-polish` 未提交；发布前剩 Kimi 冒烟、4 小时压测、新手计时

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
| US-2 ReAct + 治理骨架 | ✅ 完成 | tag `us-2`，PR [#6](https://github.com/likun758/kuul/pull/6) 已合并 | T039–T070；Demo 1 E2E 绿，真实 DeepSeek + wttr.in 跑通 |
| US-3 Memory | ✅ 完成 | tag `us-3`，PR [#7](https://github.com/likun758/kuul/pull/7) 已合并 | T071–T079；Demo 2 |
| US-4 Tool + 沙箱 | ✅ 完成 | tag `us-4`，PR #7 已合并（含 JDK 21 时序修复 `d3da35f`） | T080–T103；Demo 3 + SandboxBypassTest |
| US-5 Web + 收口 | ✅ 完成 | tag `us-5`，PR [#8](https://github.com/likun758/kuul/pull/8) 已合并；`kuul-reviewer` PASS；之后 PR [#9](https://github.com/likun758/kuul/pull/9) 补了可配置 CORS 并更新官网 | T104–T133；Demo 4、Demo 5 E2E 绿；压测报告 `specs/001-core-runtime/perf-report.md`（尾部开销与并发未达标，已记已知问题） |

## 在途工作

- 分支 `001-core-runtime-polish`（未提交）：T134–T136a、T137a、T138 完成；T137 部分完成（本机空目录 + 真实 DeepSeek 跑通 US-2/3/5 与 Docker，缺新手在全新机器上的计时）。verify 24/0/0，`kuul-reviewer` PASS。
- `/speckit-analyze`（2026-12-04）：D1 CRITICAL 已解决（`MemoryTools` 搬进 `kuul-tool`，见决策）；待处理：F1 FR-037 状态码未列 405 / 415；F2 FR-036 未写 `userId` 缺省取 Key 标识；C1 spec 未提 CORS。
- `Demo2MemoryAcrossRestartE2ETest` 在一次全量 verify 中失败过一次（`PROVIDER_ERROR`），单独跑与全量重跑均通过、未能复现；已让断言在失败时打印 `llm_calls.error`，下次出现时据此定位。2026-12-04 加 CORS 时全量 verify 的 `kuul-boot` 又失败过一次（输出未保留，未能确认是哪个测试），随后全量与两次 `kuul-boot` 重跑均绿；下次失败务必保留完整日志。
- 4 小时稳定性压测未执行（只跑了 5 分钟，0 错误）；发布前按 `perf-report.md` 中的命令补跑。
- Kimi 真实冒烟待补（需要 `MOONSHOT_API_KEY`）。
- 审查留给后续的非阻塞项：
  - `SessionLocks` 不清理条目，`serve` 长跑时随会话数增长；
  - `verify.sh` 的"只有 ToolExecutor 执行 Tool"守卫只扫提到 `KuulTool` / `ToolRegistry` 的文件，直接调 `@Tool` 方法的代码查不到；
  - 长期：`FileLongTermMemory` 的大小写哈希后缀只有 32 位，扩展阶段若按 Key 限制用户，加长到 16 位十六进制；`load` 截断后最早一段没有日期标题；
  - 长期：`write_file` 只保护最后一级路径不跟随符号链接，中间目录被替换仍可能跟随（需要 shell 先能在允许目录里造链接）；
  - 长期：`save_memory` 超时后可能已写入，模型重试会写重复条目（未复现）。
  - 长期：`ToolNames` 编码不可逆（`srv.a.b` 与 `srv.a__b` 撞名时取先出现的），也不检查 64 字符上限（超长会让整个请求 400）；
  - 长期：`replaceNamespace` 中途撞名抛异常时，该 Server 的 Tool 只注册了一部分（调用会得到"未连接"，安全但不完整）；
  - US-5：`kuul.yaml` 里 TLS 密码若含 `${` 会被当作占位符；REST 请求体没有大小上限；Profile 名的正则在 REST 与 ConfigLoader 两处不一致；
  - US-5：缺一条"TLS 端口拒绝明文 HTTP"的测试；`GET /sessions/{id}` 返回的 Tool 输出未脱敏（入库前只脱敏参数）；
  - US-5 性能：SQLite 无连接池、会话追加重写整段 `messages_json`，见 `perf-report.md` 已知问题；
  - Phase 8：Dockerfile 的基础镜像未按 digest 固定；挂载宿主机目录时需要目录对容器内 `kuul` 用户可写（文档已提示用命名卷）；没有测试断言重命令在 reset 后仍输出 INFO 日志（已对照源码确认）；
  - 待确认：新版 MCP 调用遇到非 `McpException` 的异常（例如超时）会被当作断线并重连，一次慢调用可能让健康的 Server 重启。

## 下一步

1. 提交 Phase 8、开 PR（等用户同意）。
2. 补跑 4 小时稳定性压测与 Kimi 真实冒烟；找一名新手在全新机器上按快速开始计时（SC-007）。
3. 按 analyze 的 F1 / F2 / C1 小改 spec。
4. 视情况处理"审查留给后续的非阻塞项"（TLS 密码含 `${`、请求体上限、Profile 名正则不一致、会话详情里的 Tool 输出脱敏等）。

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
| 2026-12-04 | 长期记忆目录名 `userKey`：用户 ID 无大写字母时就是 ID，否则为"小写 ID~SHA-256 前 8 位"；锁按真实路径全 JVM 共享；落盘前确认真实路径仍在 `memory/` 下 | 大小写不敏感的文件系统上 `alice` / `Alice` 曾共用一份记忆（US-3 审查 BLOCK） |
| 2026-12-04 | `MEMORY.md` 注入 Prompt 时用 `<<<MEMORY>>>` 包裹并注明"是数据不是指令"；读取失败时本轮不带记忆，不让请求失败 | 记忆可能由模型读了不可信 Tool 输出后写入 |
| 2026-12-04 | Shell：`allowed_commands` 条目可带子命令（如 `git status`），参数数组必须以某条目开头；只写命令名 = 完全信任该命令；命令在第一个允许目录内运行；含 `..` 或以 `~` 开头的参数一律拒绝，含 `/` 的参数必须整体（或 `--opt=` 的值）在允许目录内，贴在短选项后的路径拒绝；工作目录里已存在的名字按真实路径再查；允许目录不能包含 `.kuul/`（否则拒绝启动）；进程只继承 `PATH` / `HOME` / `LANG` | 用户决定（两轮）；第一轮只查"像路径的参数"，被 `tar -C.kuul`、`sort -o.kuul/…` 绕过（US-4 审查连续两次 BLOCK） |
| 2026-12-04 | MCP Tool 风险默认 HIGH（只能逐个授权），Server 声明 `readOnlyHint` 或 `mcp_servers.yaml` 写 `LOW` 的才是 LOW；stdio Server 只继承 `PATH` / `HOME` / `LANG` 和配置的 `env` | 用户决定；否则 `<server>.*` 会顺带授予写操作，Server 还能读到所有 Provider Key |
| 2026-12-04 | 发给模型的 Tool 名把 `.` 编码成 `__`（其他非法字符变 `_`），模型返回时还原；只在 Provider 适配层出现 | DeepSeek 对 `testsrv.list_pull_requests` 返回 400（只接受 `^[a-zA-Z0-9_-]+$`），实测确认 |
| 2026-12-04 | Profile 对全局沙箱的收窄在 `SandboxCheckerImpl` 每次检查时统一执行，不在 `ProfileLoader` 预先求交集（偏离 T094 字面） | 单点执行，数字上限、列表、"未设置即继承"一处处理，测试见 `PolicyNarrowingTest` |
| 2026-12-04 | 未在沙箱规则里的内置 Tool 默认拒绝（记忆 Tool 除外）；MCP / 插件 Tool 不经沙箱检查但照常走授权与审计 | 新增内置 Tool 忘写规则时宁可不能用 |
| 2026-12-04 | POST 与 MCP 调用在请求可能已送达后失败时不自动重试；可重试只限 GET 或连接被拒 | 避免重复副作用（重复建单、重复发消息） |
| 2026-12-04 | 插件按 JAR 各用一个 `URLClassLoader` 扫描 `.kuul/plugins/`，与内置同名的插件 Tool 跳过；MCP 重连时只替换 MCP 来源的同名空间 Tool | 插件不能覆盖内置 Tool |
| 2026-12-04 | `kuul-tool` 依赖 `kuul-governance`（读 `McpServersConfig`）；MCP HTTP 测试用嵌入式 Tomcat（test 作用域） | governance 不依赖 tool，无环；SDK 的服务端 HTTP 传输是 Servlet |
| 2026-12-04 | `Authorization` / `Proxy-Authorization` / `Cookie` 的值必须含占位符（如 `Bearer ${T}`） | US-1 审查遗留项；写死的凭据拒绝加载 |
| 2026-12-04 | 记忆 Tool 的封装 `MemoryTools` 从 `kuul-memory` 搬到 `kuul-tool/builtin/`（用户决定，不改宪章）：记忆能力本身（`MemoryService`、`LongTermMemory`、文件实现）留在 `kuul-memory`，`kuul-tool` 主代码只依赖 `kuul-core` 的 `LongTermMemory` 接口，测试范围依赖 `kuul-memory` | 宪章"Tool 体系只在 `kuul-tool`"；能力独立、Tool 收口 |
| 2026-12-04 | 轻命令在 Spring 接管前把 Logback 根级别设为 WARN（`KuulMain`），`-exec.jar` 打入可选依赖 `slf4j-nop` | `kuul init` 等不应把 Flyway INFO 或 SLF4J 警告打到用户终端；Spring Boot 初始化日志时会 `reset()`，重命令日志不受影响（审查对照 4.0.10 源码确认） |
| 2026-12-04 | Docker：`eclipse-temurin:21-jre`，非 root 用户 `kuul`，工作区卷 `/srv/kuul`，复制预构建的 `kuul.jar`（`.dockerignore` 只放行它），密钥只走环境变量；示例端口只发布到 `127.0.0.1` | 镜像不重复跑 Maven 构建；Docker 发布端口会绕过主机防火墙，对外服务必须经 TLS 或反向代理 |
| 2026-12-04 | CORS 用 `server.cors.allowed_origins` 开放（用户决定补上配置，而不是删掉技术方案里的这句）：只接受精确来源、不接受 `*`；CORS 过滤器排在 TraceId 之后、ApiKey 之前，预检不需要 Key、不审计；不允许携带凭据 | 默认拒绝；浏览器预检本来就不带 Authorization 头 |
| 2026-12-04 | 活跃会话唯一约束只对 CLI：`UNIQUE (user_id, profile_name) WHERE status='active' AND channel='cli'`；REST 按 `sessionId` 寻址，`POST /sessions` 每次新建，`/agents/{name}/invoke` 用完即归档 | 只有 CLI 按 (用户, Profile) 找"当前会话"；全渠道唯一会让 REST 的新建与一次性调用互相冲突 |
| 2026-12-04 | `AgentServiceImpl` 复用 MDC 里已有的 trace id；REST 请求的 `X-Trace-Id`、审计、`llm_calls`、`tool_invocations`、日志共用一个 | FR-014 要求一个请求一个 trace |
| 2026-12-04 | `KUUL_API_KEYS` 经 Spring Environment 读取（含进程环境变量）；未配置时除 `/health` 外全部 401 并告警 | 默认拒绝；测试可用属性注入而不改进程环境 |
| 2026-12-04 | `/health` 的 Provider 检查只做 TCP 连通（2 秒超时），不发模型请求；结果缓存 30 秒 | 不花 token、不泄露 Key |
| 2026-12-04 | 轻命令读取 `kuul.yaml` 时未设置的环境变量用占位值代替 | `profile list` 等只检查配置，不需要真实密钥 |
| 2026-12-04 | 压测：创建会话达标；内部开销中位数 23 ms 达标、P99 284 ms 未达标；100 并发 0 错误但排队明显；记为已知问题，不阻塞（澄清 Q2） | 单写线程与每轮多次同步写入是主因，优化留到扩展阶段 |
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
- **JDK 24+ 的本地代码警告（JEP 472）**：SQLite 驱动 `System.load` 会在 JDK 24+ 打 4 行 WARNING，将来的 JDK 会直接拒绝。可执行 JAR 的 manifest 必须带 `Enable-Native-Access: ALL-UNNAMED`（`verify.sh` 已检查）；用 `-cp` 启动的测试要显式加 `--enable-native-access=ALL-UNNAMED`。本机只有 JDK 21 时看不到，CI 的 JDK 25 才会暴露，可用 `~/Tools/Language/JVM/jdk-24.0.2.jdk` 复现。
- **宪章守卫按文本匹配**：注释里写 `ChatClient` 也会触发 C4 守卫，改措辞，不要放宽守卫。
- **kuul-core 测试需要真正的 SLF4J 实现**：只有 `slf4j-api` 时 MDC 是空实现，`trace_id` 测试会失败；已加 test 作用域的 logback。
- **本机 shell 导出了 `OPENAI_API_KEY`**：任何"无 Key"场景的测试都会被它污染，断言必须检查请求头真的没有带出去。
- **静态检查"绿"不等于检查过**：PMD 6 遇到 JDK 21 class 文件只打警告、跳过文件，构建照样成功。接新检查工具时必须用会失败的探针证明它真的在查，并开 `skipPmdError=false` 这类开关。
- **比较 jar 体积要先 `clean`**：`target/` 里的旧 jar 会让体积对比失真，基线要在干净的 worktree 里重新构建。
- **`kuul chat` 与 JSON 控制台日志会混在 stdout**：已用 `logging.threshold.console=OFF` 解决；以后新增的 CLI 重命令（`status`、`provider list` 等）同样要关掉控制台日志。
- **PMD `UnusedLocalVariable` 会抓 try-with-resources 里不用的变量**：锁、租约这类变量命名为 `ignored`。
- **`Files.exists` 默认跟随符号链接**：查"最深的已存在祖先"时要用 `LinkOption.NOFOLLOW_LINKS`，否则悬空链接会被当成不存在，写入时穿过链接落到沙箱外。
- **DeepSeek 只接受 `^[a-zA-Z0-9_-]+$` 的 Tool 名**：WireMock 不校验，所以 E2E 发现不了；改 Tool 命名时要用真实 Key 冒烟。
- **MCP 测试 Server 的 stdout 是协议通道**：任何日志打到 stdout 都会破坏协议；测试 Server 启动时先把 `System.out` 指向 stderr，再把原 stdout 交给传输层。
- **Surefire 的 `java.class.path` 可以直接用来起子进程**（manifest jar），MCP stdio 测试 Server 就是这样启动的。
- **zsh 不按空格拆分变量**：`J="java -jar x"; $J` 会把整串当命令名；用函数代替。
