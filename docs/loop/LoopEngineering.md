# kuul 循环工程

`v1.0` · `2026-11-23` · `内部讨论稿`

> 本文设计 kuul **开发过程**中的循环：AI 编码 Agent 按什么目标、在什么时机、读写什么状态、由谁验证、花多少预算、在哪里停下来等人。它把 [AI 编程指南](../init/AIProgrammingGuide.md) 里的流程，变成可以反复执行的循环和配套产物。
>
> 前置文档：[AI 编程指南](../init/AIProgrammingGuide.md) · [CLAUDE.md](../../CLAUDE.md)。状态文件：[STATE.md](STATE.md)。

<details>
<summary><b>目录</b></summary>

- [1. 什么是循环工程](#1-什么是循环工程)
- [2. 循环的六个要素](#2-循环的六个要素)
- [3. kuul 的循环](#3-kuul-的循环)
- [4. 状态：仓库记得](#4-状态仓库记得)
- [5. 验证：不信任写代码的 Agent](#5-验证不信任写代码的-agent)
- [6. 人类闸门与预算](#6-人类闸门与预算)
- [7. 从前期交互中提炼的经验](#7-从前期交互中提炼的经验)
- [8. 产物清单与用法](#8-产物清单与用法)
- [9. 局限](#9-局限)

</details>

---

## 1. 什么是循环工程

循环工程（loop engineering）是 2026 年中出现的说法：不再一句一句地提示 Agent，而是**设计驱动 Agent 的循环**。人定义目标、验证方式和停止条件，Agent 反复迭代直到完成。它被看作提示词工程、上下文工程、harness 工程之后的又一层。

一个设计良好的循环有四个特征：

- 跨轮次**持久化状态**；
- 由**独立于实现者**的机制验证结果；
- **限制推理成本**；
- 明确**什么时候需要人介入**。

参考：[Addy Osmani, Loop Engineering](https://addyosmani.com/blog/loop-engineering/) · [Loop Engineering: Building Blocks, Adoption, and Impact (arXiv)](https://arxiv.org/pdf/2608.21884) · [IBM: What is loop engineering?](https://www.ibm.com/think/topics/loop-engineering)。

> [!NOTE]
> 不要和 kuul 产品里的 ReAct 循环混淆。ReAct 循环是 kuul **运行时**的引擎，本文讲的是**开发 kuul** 时的循环。两者结构相似：ReAct 里每次 Tool 调用都必须经过 `ToolExecutor` 管线；开发循环里每次改动都必须经过 `verify.sh` 和独立审查。kuul 对 Agent 的治理要求，同样用在开发 kuul 的 Agent 身上。

kuul 适合用循环推进，原因有三：

1. **约束是硬的。** 宪章 C1–C8 大部分能被机器检查，不需要每次都靠人盯。
2. **拆解已经做好了。** 5 个 User Story、依赖顺序、每个 Story 的易错点和验收标准，都写在 AI 编程指南里。
3. **AI 的典型错误是可预测的。** 用 Spring Boot 3 / Spring AI 1.x 的旧 API、按 Bean 类型扫描 Provider、开启 Spring AI 的内部工具执行、用 `bash -c` 跑 Shell。这些都可以写成守卫。

## 2. 循环的六个要素

每个循环都要回答这六个问题。下表是 kuul 的答案和对应的产物：

| 要素 | 要回答的问题 | kuul 的做法 | 产物 |
|---|---|---|---|
| **目标** | 做到什么算完成？ | 每个 Story 的验收是一个可演示的 Demo 加 E2E 测试 | [需求分析](../init/RequirementAnalysis.md) 中的 5 个 Demo |
| **触发** | 什么时候启动？ | 人启动 Story；push / PR 触发 CI；改 `site/` 触发站点构建 | `/story-loop`、`/site-loop`、`.github/workflows/` |
| **状态** | 下一轮从哪里接着做？ | 进度、在途工作、决策、坑都写进仓库 | [STATE.md](STATE.md) |
| **执行** | 每一轮做什么？ | 每个 task 先写测试再实现，只改 1–2 个文件 | `story-loop` skill |
| **验证** | 谁来判断做对了？ | 脚本守卫 + 构建 + 另一个 Agent 审查 + 浏览器实测 | `scripts/verify.sh`、`kuul-reviewer` |
| **预算与闸门** | 什么时候停？什么必须由人决定？ | 每个 task 最多试 3 次；提交、合并、改宪章都由人决定 | §6 |

## 3. kuul 的循环

循环一层套一层：内层快而便宜，外层慢而可靠。外层不重复做内层的事，只检查内层没法检查的东西。

```mermaid
flowchart LR
  subgraph L1["Story 循环 · 每个 US 一次"]
    direction LR
    G[读 STATE + spec] --> subgraph_L0
    subgraph subgraph_L0["Task 循环 · 秒到分钟"]
      T[写失败的测试] --> I[实现] --> V["模块测试 + verify.sh --fast"]
      V -- 红，且未超 3 次 --> I
    end
    subgraph_L0 --> X["verify.sh 全量"] --> R[kuul-reviewer 审查] --> D[跑 Demo + E2E]
    R -- BLOCK --> subgraph_L0
    D --> S[更新 STATE.md]
  end
  S --> H{{人：提交 / 打 tag / PR}}
  H --> C["CI 循环：JDK 21 + 25 · 站点构建"]
  C --> M{{人：合并}}
  M --> P[部署 Pages]
```

### 3.1 Story 循环（主循环）

由 [`story-loop`](../../.claude/skills/story-loop/SKILL.md) skill 驱动，一次推进一个 User Story。

| 要素 | 内容 |
|---|---|
| 目标 | 该 Story 的 Demo 和 E2E 测试跑通；`verify.sh` 全绿；审查结果为 PASS |
| 触发 | 人执行 `/story-loop US-N`。顺序是 US-1 → US-2 →（US-3 ∥ US-4）→ US-5 |
| 准入 | 依赖的 Story 已完成；准备阶段的宪章、`spec.md`、`plan.md` 已就绪；没有别的任务的未提交改动 |
| 每轮 | 写失败的测试 → 实现 → 跑模块测试 → `verify.sh --fast` |
| 状态 | 开工读、收工写 `STATE.md`；任务列表写在应用的任务面板里 |
| 验证 | 全量 `verify.sh` + `kuul-reviewer` + 真实跑 Demo + 检查调用记录确实落库 |
| 预算 | 每个 task 最多修 3 次；同一条审查意见连续 BLOCK 两次就停 |
| 闸门 | 违反宪章、需要偏离设计、超出范围、需要提交时，都停下来问人 |

US-3 和 US-4 可以并行，各自在独立的 git worktree 里跑一个 Story 循环，互不改同一批文件。两者都会碰 `PromptBuilder` / `ContextLoader`，所以先合并的那个 Story 要先跑完回归测试，另一个再基于它 rebase。

### 3.2 站点循环

由 [`site-loop`](../../.claude/skills/site-loop/SKILL.md) skill 驱动，适用于对 `site/` 的任何修改。

| 要素 | 内容 |
|---|---|
| 目标 | 中英文同步修改；构建通过；在浏览器里实际看过 |
| 触发 | 改站点内容或样式；`docs/init/` 的设计变了，站点要跟着变 |
| 验证 | `verify.sh --fast` 检查页面对齐和英文图 → `docs:build` 检查死链 → 浏览器检查亮色和暗色、中文和英文、375px 宽度、悬停和动画 |
| 闸门 | 提交由人决定；合并到 main 后自动部署 |

这个循环强调浏览器验证，因为前期两个 bug 都是构建通过、实际效果却不对（见 §7）。

### 3.3 CI 循环

| 工作流 | 触发 | 验证内容 |
|---|---|---|
| `ci.yml` | push 到 main、PR；忽略只改 `site/` 的提交 | JDK 21 和 25 两个版本：`./mvnw verify`，再确认 `kuul.jar` 和独立 CLI JAR 都能启动并打印版本 |
| `site.yml` | 改了 `site/` | PR 上只构建；main 上构建并部署到 Pages |

CI 是唯一不在本机、也不由 Agent 控制的验证者。**建议**把 `scripts/verify.sh --fast` 加进 `ci.yml`，让宪章守卫也在 CI 上把关。这件事留给人决定，因为它会让 PR 更容易被拦下（见 STATE.md 的「待人决定」）。

### 3.4 文档与代码的漂移循环

CLAUDE.md 的规则是：**设计要改时先改文档，代码不能悄悄偏离文档。**在循环里，这条规则是一个闸门：Agent 发现实现需要偏离技术方案时，停下来提出文档修改，由人确认后再改代码。站点上的文档页也跟着同步（站点循环）。

### 3.5 暂不建立的循环

| 循环 | 为什么暂不建立 |
|---|---|
| 定时夜间守门（在 main 上定时跑 `verify.sh`） | 目前没有并行开发，PR 上的 CI 已经足够；多人或多个 worktree 并行时再加 |
| 依赖自动升级 | Boot 4 / Spring AI 2.x 的 API 还在变化，自动升级的风险大于收益；核心阶段手动升级 |
| 让 Agent 自动修 CI | 用户已经明确不需要；CI 失败由人看过之后再决定怎么修 |

## 4. 状态：仓库记得

Agent 每次开新会话都会忘记之前的事，所以状态必须写在仓库里。

kuul 的状态分四处存放，每处有明确的分工：

| 位置 | 存什么 | 谁写 | 多久变一次 |
|---|---|---|---|
| `CLAUDE.md` / 宪章 | 原则、架构要点、约定 | 人（AI 不允许修改宪章） | 很少 |
| `docs/init/` | 设计：要做什么、怎么做 | 人和 AI 一起，先改文档再改代码 | 偶尔 |
| [`docs/loop/STATE.md`](STATE.md) | 进度、在途工作、已拍板的决策、待人决定的问题、踩过的坑 | 每轮循环结束时由 AI 写 | 每个 Story 或每天 |
| git 历史和 tag | 改了什么；每个 Story 的稳定点 `us-N` | 提交 | 每次提交 |

STATE.md 的规则：

- **开工先读，收工必写。**每个循环的第一步和最后一步。
- **只记推不出来的东西。**代码结构看代码，改动看 git；STATE.md 只记进度、意图、决策和教训。
- **坑只记会再犯的。**修完的 bug 看 git 历史；会反复踩的坑（比如 JDK 路径、旧 API、CSS 优先级）才写进来。
- **决策写原因。**以后有人想推翻时，能先看到当初为什么这么定。

## 5. 验证：不信任写代码的 Agent

> [!IMPORTANT]
> 写代码的 Agent 说"完成了"不算完成。完成要由一个**不依赖它的判断**的机制确认：脚本、构建、另一个 Agent，或者浏览器里实际看到的效果。

kuul 有四层验证，越往后越慢，但能发现前面发现不了的问题：

| 层 | 工具 | 能发现什么 | 耗时 |
|---|---|---|---|
| 静态守卫 | `scripts/verify.sh --fast` | 可以用 grep 发现的宪章违规；中英文页面不对齐 | 秒级 |
| 构建 | `scripts/verify.sh` | 编译错误、测试失败、打包问题、站点死链 | 分钟级 |
| 独立审查 | `kuul-reviewer` subagent，只读 | 管线有没有被绕过、沙箱加固全不全、调用记录是否真的落库、有没有超出范围。这些需要读代码才能判断 | 分钟级 |
| 实际运行 | Demo、E2E、浏览器 | 端到端行为；悬停和动画效果；排版溢出 | 分钟级 |

`verify.sh` 的守卫和宪章的对应关系：

| 守卫 | 原则 |
|---|---|
| `kuul-core` 没有 Spring AI 的 import 或依赖；Spring AI 只出现在 provider 和 tool 两个模块 | C3 |
| 不用 `ChatClient`、不调用 `executeToolCalls`；`kuul-provider` 不把可执行的 `ToolCallback` 交给模型，传 Tool 时必须有 `DefinitionOnlyToolCallback` | C4 |
| 没有按 Bean 类型查找 `ChatModel`；没有 Spring AI 的 starter 或自动配置 | C6 |
| Shell 不经过 `sh -c`；HTTP 不自动跟随重定向；API Key 不用 `equals` 比较；仓库里没有明文密钥 | C5 |
| 没有 JPA、Hibernate、`ddl-auto` 或向量库 | C7 |
| `kuul-cli` 不依赖 `kuul-boot` | C1 |
| 中英文页面一一对应；英文页面只用英文图 | 站点约定 |

守卫本身也验证过：故意放进 6 处违规（Spring AI import、按类型查找 `ChatModel`、`bash -c`、打开内部工具执行、chat options 没有关闭内部工具执行、英文页面用中文图），6 处都被拦下；清理后恢复全绿。

> [!WARNING]
> 只写日志不算落库，跑通构建不算效果正确。前期站点悬停失效的 bug 就是构建通过、只有在浏览器里实际悬停才发现的。凡是"看起来对"和"实际对"可能不一样的地方，都要实际跑一遍。

## 6. 人类闸门与预算

### 6.1 必须停下来问人的时刻

| 时刻 | 为什么 |
|---|---|
| 提交、打 tag、push、开 PR、合并 | 用户多次明确表示"先不提交"，提交时机由人决定 |
| 觉得宪章的某条原则有问题 | 宪章不允许 AI 修改，只能提出来 |
| 实现需要偏离技术方案 | 先改文档，代码不能悄悄偏离 |
| 想做的东西属于扩展阶段 | 范围（C2）是硬约束，哪怕只要一行代码 |
| 预算用完 | 见 §6.2 |
| 需要真实 API Key、产生费用 | DeepSeek / Kimi 冒烟测试单独执行，由人提供 Key |
| 发现之前做过的决策需要推翻 | 例如 jar 体积，当初的决定是"先保持现状" |

### 6.2 预算

| 预算 | 上限 | 超出时 |
|---|---|---|
| 单个 task 的修复次数 | 3 次 | 把失败原因和已经尝试过的办法写进 STATE.md，然后问人 |
| 同一条审查意见连续 BLOCK | 2 次 | 问人：是代码有问题还是审查标准有问题 |
| 单个 task 改动的文件数 | 1–2 个 | 继续拆分 task |
| 测试里调用真实模型 | 0 次 | 用脚本化的模拟 Provider 或 WireMock |
| 并行的写代码 Agent | 每组文件 1 个 | 不同 worktree，不碰同一批文件 |

还有一条不设上限、但必须遵守：**不能为了让测试变绿而放宽测试或守卫。**

## 7. 从前期交互中提炼的经验

这些经验来自项目初始化阶段的实际交互，每条都落实到了某个产物里：

| 发生了什么 | 教训 | 落实到哪里 |
|---|---|---|
| 本机没有系统 Java，第一次构建失败 | 环境信息必须持久化，不能每次重新摸索 | CLAUDE.md、STATE.md 的「踩过的坑」、`verify.sh` 自动设置 `JAVA_HOME` |
| 子模块重复声明 `repackage`，执行了两次 | parent POM 已经做的事，子模块不要再做 | STATE.md 的「踩过的坑」 |
| 125 MB 的 jar：讨论后决定"先保持现状" | 决策要连同原因一起记下来，否则下次又会被重新讨论 | STATE.md 的「已拍板的决策」 |
| 入场动画的样式优先级更高，导致悬停失效；构建是通过的 | 交互类效果只能在浏览器里验证 | `site-loop` 的第 2 步第 3 项 |
| 英文 SVG 有两行文字超出方框 | 翻译之后要测量排版 | `site-loop`；用脚本测量文字边界 |
| 窗格隐藏时截图失败；滚动后截图是空白 | 工具本身也有坑，要写下来 | STATE.md、`site-loop` |
| 文档格式整理时用多个 Agent 并行处理 | 互相独立、不改同一批文件的任务才能并行 | §6.2 的并行预算；US-3 ∥ US-4 用 worktree |
| 用户多次说"先不提交"，也不需要自动修 CI | 外部可见的操作由人决定 | §6.1；两个 skill 的最后一步 |
| PR #1 合并后，本地还停在旧分支 | 合并之后从最新的 main 拉新分支 | STATE.md 的「踩过的坑」 |
| 站点修改都是中英文成对进行的 | 双语同步是机器能检查的约定 | `verify.sh` 的页面对齐检查 |

## 8. 产物清单与用法

| 产物 | 作用 | 用法 |
|---|---|---|
| [`docs/loop/LoopEngineering.md`](LoopEngineering.md) | 本文：循环的设计和原因 | 修改循环之前先读 |
| [`docs/loop/STATE.md`](STATE.md) | 持久化状态 | 每个循环开始时读、结束时写 |
| [`scripts/verify.sh`](../../scripts/verify.sh) | 独立验证器 | `scripts/verify.sh --fast`（秒级）；`scripts/verify.sh`（全量）；`--no-site` 跳过站点构建 |
| [`.claude/agents/kuul-reviewer.md`](../../.claude/agents/kuul-reviewer.md) | 只读的审查 subagent | Story 结束和提交前调用，返回 `VERDICT: PASS / BLOCK` |
| [`.claude/skills/story-loop/SKILL.md`](../../.claude/skills/story-loop/SKILL.md) | Story 循环的执行步骤 | `/story-loop US-1` |
| [`.claude/skills/site-loop/SKILL.md`](../../.claude/skills/site-loop/SKILL.md) | 站点循环的执行步骤 | 改 `site/` 时自动触发，也可以用 `/site-loop` 调用 |

一个 Story 从头到尾的样子：

```text
人：/story-loop US-1
Agent：读 STATE.md → 检查准入条件 → 读宪章、spec、指南 §4.1 → 列出任务
       逐个 task：写测试 → 实现 → 模块测试 → verify.sh --fast（每个 task 最多修 3 次）
       全量 verify.sh → kuul-reviewer → 契约测试和真实 Key 冒烟测试（没有 Key 就如实说明跳过了）
       更新 STATE.md → 汇报结果 → 问："提交并打 tag us-1？"
人：好
```

## 9. 局限

- **理解债。**循环跑得越顺，人读代码就越少。审查 Agent 可以拦住违规，但不能替人理解系统。建议每个 Story 结束时，人至少读一遍 `ToolExecutor` 管线和沙箱相关的改动。
- **静态守卫是 grep。**可能误报（注释或字符串里出现了被禁止的写法），也可能漏报（用反射或换一种写法绕过）。守卫只是第一层，后面还有审查和实际运行。
- **目前多数守卫是空转的。**业务代码还没写，守卫现在全绿，并不能说明什么。等 US-1 开始，守卫才真正起作用。到时候需要根据实际代码调整匹配规则。
- **skill 和 agent 要新会话才加载。**本文的产物在下一个 Claude Code 会话中生效。
- **宪章还没生成。**`.specify/memory/constitution.md` 生成后，`verify.sh` 和 `kuul-reviewer` 要对照新宪章复核一遍，以宪章为准。
