# Contract: 配置文件

**Spec**: FR-001、FR-027、FR-033、FR-040a、FR-042 · JSON Schema 文件放在 `kuul-governance/src/main/resources/schema/`，
用 networknt json-schema-validator（Draft 2020-12）校验，报错带 JSON Pointer 字段路径。

## 密钥规则（所有配置文件通用）

- 值可以是 `${ENV_NAME}`（环境变量）或 `${file:/path/to/secret}`（独立密钥文件，读取后去掉末尾换行）。
- 敏感键（键名匹配 `(?i)(api[_-]?key|token|secret|password)`）的值**必须**是上述占位符，否则拒绝加载。
- `Authorization`、`Proxy-Authorization`、`Cookie` 这类请求头的值**必须含有**占位符（如 `Bearer ${CRM_TOKEN}`），写死的凭据拒绝加载。
- 占位符解析失败 → `ConfigException`，消息包含：文件、字段路径、环境变量名 / 文件路径。

## `.kuul/kuul.yaml`

```yaml
providers:
  deepseek:
    type: openai-compatible          # 核心阶段只支持 openai-compatible；anthropic 等属扩展阶段
    base_url: https://api.deepseek.com
    api_key: ${DEEPSEEK_API_KEY}
    model: deepseek-chat
    # timeout: 60s                   # 可选，单次请求超时；不做隐式重试，每次尝试对应一条 llm_calls 记录
sandbox:                              # 全局上限，Profile 只能收窄；缺某一段 = 该类操作一律拒绝
  file:
    allowed_paths: [./workspace]      # 相对路径以 .kuul/ 的上一级目录为基准；任何根目录都不能包含 .kuul/，否则拒绝启动
    max_file_bytes: 1048576
  shell:
    allowed_commands: [ls, "git status", "git log"]   # 见下方"Shell 规则"
    timeout_seconds: 30
    max_output_bytes: 65536
  http:
    allowed_domains: [api.weather.example, "*.internal.example"]
    max_response_bytes: 1048576
    max_redirects: 5
server:
  port: 8080
  tls:                                # 澄清 Q3：可选
    enabled: false
    cert: ./certs/server.crt          # PEM；或 keystore + keystore_password
    key: ./certs/server.key
    # keystore: ./certs/kuul.p12
    # keystore_password: ${KUUL_TLS_KEYSTORE_PASSWORD}
  cors:                               # 可选；不写或为空 = 关闭
    allowed_origins: [https://console.example.com]   # 精确来源 scheme://host[:port]，不接受 * 和路径
session:
  idle_timeout: 30m
agent:
  deadline: 60s
  tool_timeout: 30s                   # 单次 Tool 执行上限（ToolExecutor 统一施加）
```

## `.kuul/profiles/<name>.yaml`

```yaml
name: default
identity:
  agent_name: 默认助手
  description: 开箱即用的通用助手
  prompt_file: SOUL.md               # 或 prompt: "…"（二选一）
provider:
  name: deepseek                     # 必须在 kuul.yaml 中声明
  temperature: 0.2
  # fallback: …                      # 扩展点，核心阶段忽略并告警
tools: [read_file, write_file, list_dir, http_get, save_memory, recall_memory, github.*]
skills: [daily-report]
policy:                              # 只能收窄 sandbox
  file: { allowed_paths: [./workspace/reports] }
  http: { allowed_domains: [api.weather.example] }
channels: [cli]                      # cli | rest；不写时默认只开放 cli
bootstrap: [AGENTS.md, SOUL.md, USER.md]
settings:
  max_iterations: 10
  max_history_turns: 20
```

授权规则：`tools` 是 allow-list。`*`、`<ns>.*` 只匹配 `risk=LOW` 的 Tool；`shell`、`write_file`、`http_post` 等 HIGH 风险 Tool 必须逐个写出。

Shell 规则（`sandbox.shell.allowed_commands`）：

- 条目可以只写命令名（如 `ls`），也可以带固定的子命令（如 `git status`）。只写命令名 = 信任这个命令能做的一切（例如 `git` 可经 `-c alias.x=!…` 执行任意代码），所以 `git`、`kubectl` 这类命令应写成具体子命令；
- 调用的参数数组必须以某个条目的全部词开头（`git status --short` 匹配 `git status`，`git -c … status` 不匹配）；
- 工作目录：命令在第一个允许目录（Profile 收窄时取 Profile 的第一个）里运行；没有 `file.allowed_paths` 时不能用 shell；
- 路径守卫：含 `..` 或以 `~` 开头的参数一律拒绝（`..` 由程序按磁盘解析，可能穿过符号链接）；含 `/`、`\` 的参数必须整体（或 `--opt=value` 的值）是允许目录内的路径，贴在短选项后的路径（`-o/etc/x`）一律拒绝；不含这些字符的参数只能指向工作目录内的名字，若它已存在则按真实路径再检查一次（防符号链接）；
- 拒绝 `; | & $ \` < >` 和换行；命令名不能是路径；进程只拿到 `PATH`、`HOME`、`LANG` 三个环境变量。

## `.kuul/mcp_servers.yaml`

```yaml
github:
  transport: stdio                   # stdio | http
  protocol: auto                     # auto（默认）| 2026-07-28 | 2025-11-25；auto 先用新版，不支持时退回旧版
  command: npx
  args: [-y, "@modelcontextprotocol/server-github"]
  env: { GITHUB_TOKEN: ${GITHUB_TOKEN} }
  risk: { list_pull_requests: LOW }  # 可选。未写的 Tool 默认 HIGH（只能逐个授权），除非 Server 声明 readOnlyHint
crm:
  transport: http
  url: https://crm.internal/mcp
  headers: { Authorization: "Bearer ${CRM_TOKEN}" }
```

注册名为 `<server>.<tool>`。Server 名匹配 `^[a-z][a-z0-9-]{0,31}$`。发给模型时，名字中 `[A-Za-z0-9_-]` 以外的字符（如 `.`）会编码成 `__`，模型返回的调用再还原（OpenAI 兼容接口只接受 `^[a-zA-Z0-9_-]+$`）。
