# Contract: CLI（`kuul`）

**Spec**: FR-041 ~ FR-044 · **入口**：`io.kuul.boot.KuulMain` → `io.kuul.cli.KuulCommand`（Picocli）

全局选项：`--workspace <dir>`（默认当前目录下的 `.kuul/`）、`--help`、`--version`。
退出码：`0` 成功；`1` 运行错误；`2` 用法 / 配置错误。错误信息写 stderr，格式：`kuul: <what> (<file>:<field path>) — <how to fix>`。

| 命令 | 类别 | 行为 | Story |
|---|---|---|---|
| `init` | 轻 | 生成工作区、Bootstrap、`kuul.yaml` / `mcp_servers.yaml` 模板、`profiles/default.yaml`，初始化数据库；已存在的文件跳过并提示 | US-2（数据库初始化在 US-5 补上） |
| `chat [--profile p] [--message m]` | 重 | 交互对话（`/quit` 退出）；`--message` 发一条后退出，stdout 输出回复 | US-2 |
| `serve [--port n]` | 重 | 启动 HTTP 服务（默认 8080） | US-5 |
| `gateway` | 重 | 常驻运行，核心阶段等同 `serve` | US-5 |
| `status` | 重 | 工作区、Profile、Provider 连通性、MCP 连接、数据库状态 | US-5 |
| `profile list` | 轻 | 列出 Profile 及校验结果 | US-5 |
| `profile create <name>` | 轻 | 从模板生成新 Profile，已存在则报错 | US-5 |
| `profile show <name>` | 轻 | 打印 Profile（密钥引用原样显示 `${...}`） | US-5 |
| `profile delete <name>` | 轻 | 删除 Profile 文件（需 `--yes`） | US-5 |
| `provider list` | 重 | 列出 Provider 及连通性 | US-5 |
| `tool list [--profile p]` | 重 | 列出 Tool（含 MCP），带风险等级与来源 | US-5 |
| `session list [--status s]` | 轻 | 直接读 SQLite 列出会话 | US-5 |
| `audit tail [-n N] [-f]` | 轻 | 读取当天审计 JSONL | US-5 |

轻命令不启动 Spring；重命令通过 `KuulMain` 启动 `KuulApplication`。独立的 `kuul-cli-*-exec.jar` 只包含轻命令。
