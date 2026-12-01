# kuul 开发状态

> 循环的持久化状态：**Agent 会忘，仓库记得**。每一轮循环开工时先读这份文件，收工时更新它。
>
> 只记录无法从代码和 git 历史推出来的东西：进度、在途工作、已拍板的决策、待人决定的问题、踩过的坑。规则见 [LoopEngineering.md](LoopEngineering.md) §4。

**最后更新**：2026-11-23 · **当前阶段**：准备阶段（主体开发尚未开始）

## 进度

| 阶段 | 状态 | 稳定点 | 备注 |
|---|---|---|---|
| 设计文档 | ✅ 完成 | `ae827fb` | `docs/init/` 五份文档 |
| Maven 骨架 | ✅ 完成 | PR [#1](https://github.com/likun758/kuul/pull/1) 已合并 | 10 个模块，能编译、测试、打包；CI 覆盖 JDK 21 / 25 |
| 项目官网 | 🔄 在途 | PR [#2](https://github.com/likun758/kuul/pull/2) 待合并 | 合并后自动部署到 GitHub Pages |
| 循环工程 | 🔄 在途 | 未提交 | 本目录、`scripts/verify.sh`、`.claude/agents/`、`.claude/skills/` |
| 准备阶段 | ⏳ 未开始 | — | Spec-Kit 生成 `constitution.md`、`spec.md`、`plan.md` |
| US-1 对接 LLM | ⏳ 未开始 | tag `us-1` | 依赖：准备阶段 |
| US-2 ReAct + 治理骨架 | ⏳ 未开始 | tag `us-2` | Demo 1 |
| US-3 Memory | ⏳ 未开始 | tag `us-3` | Demo 2，可与 US-4 并行 |
| US-4 Tool + 沙箱 | ⏳ 未开始 | tag `us-4` | Demo 3，可与 US-3 并行 |
| US-5 Web + 收口 | ⏳ 未开始 | tag `us-5` | Demo 4、Demo 5 |

## 在途工作

- PR #2（`feat/website`）：官网和 Pages 部署。CI 结果待确认；合并后检查 <https://likun758.github.io/kuul/> 能否打开。
- 循环工程产物尚未提交，等用户确认。

## 下一步

1. 合并 PR #2，确认站点上线。
2. 准备阶段：用 Spec-Kit 生成宪章、`spec.md`、`plan.md`，人工审阅后提交。
3. 启动 US-1 的 Story 循环（`/story-loop US-1`）。

## 已拍板的决策

| 日期 | 决策 | 原因 |
|---|---|---|
| 2026-11-23 | `kuul.jar` 保持约 125 MB，暂不瘦身 | 体积主要来自 `openai-java-core`；只影响分发和启动，不影响功能 |
| 2026-11-23 | `kuul-cli` 单独 shade 出 `-exec.jar`，只含轻命令 | 不启动 Spring 也能查版本、看帮助 |
| 2026-11-23 | 官网用 VitePress，中文在根路径、英文在 `/en/` | 两边页面一一对应，便于同步检查 |
| 2026-11-23 | 英文页面的架构图单独翻译，放在 `site/public/images/en/` | 中文原图保持不变 |

## 待人决定

- 架构图是白底，暗色模式下不协调。是否要做暗色版本？
- 是否给仓库开启分支保护（要求 CI 通过才能合并）？
- 是否把 `scripts/verify.sh --fast` 加进 `ci.yml`，让宪章守卫也在 CI 上把关？

## 踩过的坑

只记会再犯的，修完的 bug 本身看 git 历史。

- **本机没有系统 Java**：构建前设置 `JAVA_HOME=~/Tools/Language/JVM/jdk-21.0.8.jdk/Contents/Home`，并用 `./mvnw`。
- **Boot 4 / Spring AI 2.x 的 API 和训练数据不同**：先查官方文档再写；编译报错往往说明用了旧 API。
- **parent POM 已经绑定了 `repackage`**：子模块再声明一次会执行两遍。
- **CSS 优先级**：入场动画的 `.motion .reveal.in` 盖掉了 `.card:hover`。悬停、动画这类问题只有在浏览器里实际操作才能发现，构建通过不代表效果正确。
- **浏览器预览**：窗格隐藏时截图会失败；滚动后立刻截图可能是空白，需要稍等。
- **英文 SVG 比中文长**：翻译后要量一下文字是否超出方框（`verify.sh` 不查这一项，要在浏览器里检查）。
- **PR 合并后**：原分支不要再复用，从最新的 `main` 拉新分支。
