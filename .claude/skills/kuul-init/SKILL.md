---
name: kuul-init
description: >-
  给 kuul 已有的 10 模块骨架补齐工程地基：结构化日志、`.editorconfig`、Google 格式（Spotless）、
  阿里编码规约（PMD 7 规则集）、代码安全检查（SpotBugs + Find Security Bugs、OWASP Dependency-Check）、
  宪章守卫补充、CI 与 pre-commit。幂等，只补缺的部分。当用户说「初始化工程地基 / 加开发规范 /
  加格式化 / 加代码安全检查 / 加 pre-commit」或输入 /kuul-init 时使用。不实现任何业务功能。
---

# kuul-init：工程地基

把"每个 Story 都要用、但不属于任何 Story"的工程设施一次装好。业务能力（五大能力 + 治理基线）走 `/story-loop`，不在这里做。

下面「不做什么」列出了常见脚手架里有、但 kuul 有意不做的部分及原因，执行时不要加回来。

## 不做什么（和宪章 / 设计文档冲突，或属于其他阶段）

| 不做 | 原因 |
|---|---|
| 新建 Maven 模块 | 10 个模块已存在且不增减（C1）。这里只检查骨架，不重建 |
| Spring Boot 3.x、Spring AI Alibaba BOM | 基线是 Boot 4.0.10 + Spring AI 2.0.3，只用非 starter 模块（C1、C3、C6） |
| Spring Data JPA、数据源、建表 | 禁止 JPA（C7）；SQLite + `JdbcClient` + Flyway 的建表属于 US-5（tasks T112） |
| Actuator、Micrometer、Prometheus | 技术方案 §13 和扩展分析把"可观测"列为扩展阶段；健康检查是 `GET /api/v1/health`（US-5） |
| springdoc / Swagger UI | 扩展分析把"OpenAPI 文档"列为扩展阶段；另外它会多出未鉴权端点（违反"除 `/health` 外都鉴权"） |
| 统一响应体 `ApiResponse<T>` | 契约 [rest-api.md](../../../specs/001-core-runtime/contracts/rest-api.md) 规定成功时直接返回资源，只有错误用统一结构 `{code, message, traceId, timestamp}` |
| `GlobalExceptionHandler`、错误码 | 属于 US-5（kuul-web），按契约实现，不提前做 |
| logstash-logback-encoder | Boot 4 自带结构化日志（`logging.structured.*`），不需要额外依赖 |
| Checkstyle（`google_checks.xml`） | 格式由 Spotless 负责，命名等规约由 PMD 规则集负责；`google_checks` 默认 2 空格缩进，和现有代码（AOSP，4 空格）冲突 |
| p3c-pmd（阿里官方 PMD 插件） | 基于 PMD 6，读不了 JDK 21 的 class 文件，会静默跳过文件而构建仍绿（2026-12-02 实测，见 STATE.md） |
| 每步自动 `git commit` | 提交、打 tag、push 都要用户明确同意（CLAUDE.md） |

## 0. 开工前

1. 读 `docs/loop/STATE.md`、`CLAUDE.md`、`.specify/memory/constitution.md`。工作区有别的未提交改动时，先停下问用户。
2. 设置 JDK：`export JAVA_HOME=~/Tools/Language/JVM/jdk-21.0.8.jdk/Contents/Home`，只用 `./mvnw`。
3. **先盘点，再动手**（幂等）。逐项检查下面 1–8 步的产物是否已存在、是否生效，只做缺的部分；已有的不覆盖。把盘点结果列给用户。
4. 和用户确认参数（有默认值就直接用，只在有分歧时问）：
   - 格式风格：默认 **AOSP**（4 空格，与现有代码一致）；选 GOOGLE（2 空格）会重排全部代码。
   - Dependency-Check 的阈值：默认 `failBuildOnCVSS=7`。
5. **设计文档先行**：这些工具是新的技术选型。动 `pom.xml` 前，先在 `docs/init/TechnicalSolution.md` §1.1 技术选型表加"代码规范""安全扫描"两行，在 §13.2 测试策略里写明检查项，并把改动给用户看。

## 1. 检查骨架（只读）

- 10 个模块都在根 `pom.xml` 的 `<modules>` 里：core、provider、memory、tool、governance、storage、web、channel、cli、boot。
- `./mvnw -q package` 通过；`java -jar kuul-boot/target/kuul.jar --version` 和 `java -jar kuul-cli/target/kuul-cli-*-exec.jar --version` 都能输出版本。
- `scripts/verify.sh --fast` 全绿。

任一不满足就停下报告，不在本 skill 里修业务代码。

## 2. 插件版本管理

- 版本号全部放在根 `pom.xml` 的 `<properties>`，插件写在 `<pluginManagement>` 或根 `<build><plugins>`，子模块不写版本（CLAUDE.md 工程约定）。
- **版本以实施时的最新稳定版为准，先查再锁**：用 Maven Central 或插件官网确认最新版，并确认它支持 JDK 21 **和** 25 的 class 文件（CI 两个 JDK 都跑）。不凭记忆写版本号。
- 每加一个插件就跑一次 `./mvnw -q verify`，绿了再加下一个。

## 3. 结构化日志（对应 tasks T007）

- 用 Boot 4 自带的结构化日志：在 `kuul-boot/src/main/resources/application.yaml` 配 `logging.structured.format.console` / `logging.structured.format.file`。先查 Boot 4.0 文档确认属性名和可选格式（`ecs` / `logstash` / `gelf`），不要凭记忆写。
- MDC 键是 `trace_id`（由 `TraceContext` 写入，tasks T021）；文件日志写到 `.kuul/logs/app/`。
- 本地开发保留可读的控制台格式：用 Spring profile（如 `dev`）切换，默认（生产）是 JSON。
- 完成后在 `specs/001-core-runtime/tasks.md` 里把 T007 勾掉，避免 US 阶段重复做。

## 4. `.editorconfig`

根目录新建：UTF-8、LF、文件末尾换行、去行尾空格；`*.java` 4 空格（或按第 0 步选的风格）；`*.{yml,yaml,json,xml,md}` 2 空格；`*.md` 不去行尾空格。

## 5. 格式：Spotless + google-java-format

- 插件 `com.diffplug.spotless:spotless-maven-plugin`，`<googleJavaFormat><style>AOSP</style></googleJavaFormat>`，加 `<removeUnusedImports/>`；`check` 目标绑定到 `verify`。
- 范围只含 `src/main/java`、`src/test/java`；不碰 `site/`、`.specify/`、生成代码。
- 第一次接入时跑 `./mvnw spotless:apply`，**格式化改动单独成一个提交**（等用户同意），不和配置改动混在一起，方便审查。
- google-java-format 在 JDK 21+ 上运行需要 `--add-exports`；Spotless 通常自己处理。若 `check` 报模块访问错误，按 Spotless 文档在 `.mvn/jvm.config` 里补，不要关掉检查。

## 6. 编码规约：阿里手册 → PMD 7 规则集

- `maven-pmd-plugin`（用 PMD 7 的最新版），通过插件依赖把 `pmd-core` / `pmd-java` / `pmd-javascript` / `pmd-jsp` 锁到最新 PMD 7；规则集是仓库里的 `config/pmd/kuul-ruleset.xml`。`check` 绑定到 `verify`，`failOnViolation=true`、`printFailingErrors=true`、**`skipPmdError=false`**（解析失败必须让构建失败，不能静默跳过）、`includeTests=false`。
- 规则集只引用 PMD 内置规则，每条规则上方注明对应的手册章节（命名风格、常量定义、OOP、集合、并发、控制语句、异常、日志、安全）；项目自加的规则标"kuul"。已有规则集时只补缺，不删规则。
- 两条 kuul 特有的取舍，改动前先问用户：
  - `AvoidCatchingGenericException` 不禁 `Exception` / `RuntimeException`：`ToolExecutor` 和 ReAct 循环必须把一切异常转成 `ToolResult`；
  - 禁 `synchronized`（方法级和语句级）：虚拟线程上会钉住载体线程，用 `ReentrantLock`。
- 加规则前，先从本机 `pmd-java` jar 的 `category/java/*.xml` 确认规则名存在、没有被标 `deprecated`；被废弃的换成 PMD 推荐的替代规则。
- **不要换回 p3c-pmd**：它基于 PMD 6，见上方「不做什么」。如果将来要覆盖 PMD 内置规则表达不了的条目，先问用户是否值得自写 PMD 7 规则。
- 和格式冲突时以 google-java-format 为准（它能自动修）。个别误报在代码处用 `@SuppressWarnings("PMD.<Rule>")` 并写原因，不在规则集里整条关掉。

## 7. 代码安全检查

**SpotBugs + Find Security Bugs**（进 `verify`）
- `com.github.spotbugs:spotbugs-maven-plugin`，`effort=Max`、`threshold=Medium`，插件 `com.h3xstream.findsecbugs:findsecbugs-plugin`，`check` 绑定到 `verify`。
- 误报写进 `config/spotbugs/exclude.xml`，**每条精确到类 + bug pattern，并附原因**；禁止按包或整类 pattern 排除。kuul 的沙箱代码（Shell、文件、HTTP）是 Find Security Bugs 的重点区域，这里的报警先当真问题看。

**OWASP Dependency-Check**（不进默认 `verify`）
- `org.owasp:dependency-check-maven` 放在 Maven profile `security` 里：`./mvnw -Psecurity verify`。它要下载 NVD 数据库，很慢，且需要 `NVD_API_KEY`（环境变量，绝不写进仓库）。
- `failBuildOnCVSS` 按第 0 步的阈值；抑制文件 `config/dependency-check/suppressions.xml` 每条写 CVE、原因、复查日期。
- 已知的大依赖（如 `openai-java-core`，见 memory 中的 jar 体积决定）出现报警时，如实报告，不顺手升级或替换，交给用户决定。

## 8. 宪章守卫补充（`scripts/verify.sh`）

在 `--fast` 段加，保持秒级：
- 禁止 `System.out` / `System.err` / `printStackTrace()`：只允许出现在 `kuul-cli`（Picocli 输出）和 `kuul-channel`（终端交互）的 `src/main`；其他模块一律走 SLF4J。
- 加完用探针文件验证守卫确实会失败，然后删掉探针。不能为了让现有代码通过而放宽规则；现有代码违规就先修代码。

## 9. CI 与 pre-commit

**CI**（`.github/workflows/ci.yml`）
- 现有 `./mvnw -B -ntp verify` 会自动带上 Spotless、PMD、SpotBugs，不需要新步骤；在它前面加一步 `scripts/verify.sh --fast`（宪章守卫上 CI；STATE.md「待人决定」里有这一项，先问用户）。
- 新建 `.github/workflows/security.yml`：每周定时 + `pom.xml` 变更的 PR 时跑 `./mvnw -B -ntp -Psecurity verify`，`NVD_API_KEY` 走仓库 Secret；缓存 NVD 数据目录。
- 两个 JDK（21、25）矩阵保持不变。

**pre-commit**（本地，自愿安装）
- `scripts/pre-commit`：跑 `./mvnw -q spotless:check` 和 `scripts/verify.sh --fast`；失败时提示 `./mvnw spotless:apply`。
- `scripts/install-hooks.sh`：把它链接到 `.git/hooks/pre-commit`。只提供脚本，不替用户安装；在 CLAUDE.md「构建与测试」里写一行用法。

## 10. 验证

全部要实际跑，不能只看配置：

1. `./mvnw clean verify` 全绿（JDK 21）。本机若有 JDK 25 也跑一次；没有就如实说明"JDK 25 由 CI 覆盖，本地未验证"。
2. `scripts/verify.sh` 全量绿。
3. 负面探针，每个都要看到构建失败、再删掉探针：
   - 一行格式错误 → `spotless:check` 失败；
   - 一个违反阿里命名规约的类（如小写开头的类名）→ PMD 失败（`ClassNamingConventions`）；
   - `Runtime.getRuntime().exec("ls " + arg)` → SpotBugs（Find Security Bugs `COMMAND_INJECTION`）失败；
   - 非 cli / channel 模块里的 `System.out.println` → `verify.sh --fast` 失败。
4. `java -jar kuul-boot/target/kuul.jar --version` 仍然可用，jar 体积变化不超过几十 KB（检查插件没把东西打进 fat JAR）。
5. `-Psecurity` 只在设置了 `NVD_API_KEY` 时跑；没设置就写"已跳过"，不能写成通过。

## 11. 收尾

1. 更新 `docs/loop/STATE.md`：进度（工程地基完成）、拍板的决策（风格、插件版本、规则集取舍、CVSS 阈值）、踩过的坑。
2. 同步 `CLAUDE.md`「构建与测试」：`spotless:apply`、`-Psecurity`、`install-hooks.sh` 的用法；「提交前审查清单」加"`verify` 中格式、规约、安全检查全绿"。
3. 向用户汇报：改了哪些文件、每步的验证输出、跳过了什么、哪些需要用户决定（如 CI 上加守卫、`NVD_API_KEY` Secret）。
4. **问用户再提交**。建议分两个提交：① 工具配置和文档；② `spotless:apply` 的格式化改动。

## 完成标准

- [ ] 骨架检查通过（10 模块、两个 jar 可用、`verify.sh --fast` 绿）
- [ ] 结构化 JSON 日志带 `trace_id`，开发 profile 可读；T007 已勾
- [ ] `.editorconfig` 就位
- [ ] Spotless（AOSP）、PMD 7 规则集、SpotBugs + Find Security Bugs 都绑定到 `verify` 并生效（负面探针证明）
- [ ] Dependency-Check 在 `-Psecurity` 和 `security.yml` 中可用，密钥只走环境变量 / Secret
- [ ] `verify.sh` 新守卫生效，CI / pre-commit 脚本就位
- [ ] 技术方案、CLAUDE.md、STATE.md 已同步
- [ ] 没有引入 JPA、Actuator、springdoc、Spring AI starter，没有新增模块，没有明文密钥
