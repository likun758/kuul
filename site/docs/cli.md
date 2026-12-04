# CLI 命令

kuul 的 CLI 基于 Picocli，入口就是 `kuul.jar`。下文把 `java -jar kuul.jar` 简写为 `kuul`。

## 命令一览 <Badge type="tip" text="可用" />

| 命令 | 说明 | 类型 |
|---|---|---|
| `--version` / `--help` | 打印版本 / 帮助；不带参数时打印版本和用法 | 轻 |
| `init` | 初始化 `.kuul/` 工作区并建好数据库，不覆盖已有文件 | 轻 |
| `profile list \| create \| show \| delete` | 管理 Profile；`list` 同时显示是否校验通过，`delete` 需要 `--yes` | 轻 |
| `session list` | 列出会话（新的在前）；`--status active\|archived`、`--limit`（默认 50） | 轻 |
| `audit tail` | 查看最近的审计记录；`-n`（默认 20），`-f` 持续跟随 | 轻 |
| `chat` | 交互对话；`--message` 发单条消息，`--profile` 选 Profile；`/quit` 退出 | 重 |
| `serve` | 启动 HTTP 服务；端口取 `kuul.yaml` 的 `server.port`（默认 8080），`--port` 可覆盖 | 重 |
| `gateway` | 常驻守护进程；1.0 等同于 `serve`，扩展阶段承载 IM 渠道 | 重 |
| `status` | 工作区、Profile、Provider、MCP Server 与数据库的状态 | 重 |
| `provider list` | 列出 Provider 及连通性 | 重 |
| `tool list` | 列出已注册的 Tool 及风险等级、来源（含 MCP）；`--profile` 只看该 Profile 授权的 | 重 |

全局选项 `--workspace <dir>` 指定工作区（默认当前目录下的 `.kuul/`），写在子命令前后都可以。

CLI 也可以不启动 Spring 单独运行（只包含轻命令；重命令会提示需要 `kuul.jar`）：

```bash
java -jar kuul-cli/target/kuul-cli-0.1.0-SNAPSHOT-exec.jar --version
```

## 轻命令与重命令

- **轻命令**不启动 Spring，直接读写文件或用 JDBC，亚秒级完成；
- **重命令**启动 Spring 上下文，需要初始化 Provider 和 MCP 连接，常驻服务启动 2–4 秒。

三种运行模式（`chat`、`serve`、`gateway`）只是接入层不同，共享同一份 Profile、同一套引擎和存储。

## 示例

```bash
kuul init
kuul profile create sales-insight
kuul chat --profile sales-insight
kuul chat --message "总结一下昨天的告警"
kuul serve --port 9090
kuul session list --status active
kuul audit tail -n 50
```
