# Configuration & Profile

<Badge type="tip" text="available" /> All three configuration files are validated against built-in JSON Schemas at load time; a wrong field is reported with its path.

## kuul.yaml

Instance-level configuration: providers, sandbox allowlists, server port.

```yaml
providers:
  deepseek:
    type: openai-compatible
    base_url: https://api.deepseek.com
    api_key: ${DEEPSEEK_API_KEY}
    model: deepseek-chat
    # timeout: 60s          # optional: per-request timeout

sandbox:              # global ceiling; Profiles can only narrow it
  file:
    allowed_paths: [./workspace]   # relative to the directory that contains .kuul/; must not contain .kuul/
  shell:
    allowed_commands: [ls, "git status", "git log", "kubectl get"]   # may name a subcommand; a bare name trusts the command fully
  http:
    allowed_domains: ["*.github.com", api.weather.example]

server:
  port: 8080
  tls:                   # optional built-in HTTPS, off by default
    enabled: false
    cert: ./certs/server.crt   # relative to .kuul/ (sandbox paths are relative to its parent)
    key: ./certs/server.key
    # or keystore: ./certs/kuul.p12 + keystore_password: ${KUUL_TLS_KEYSTORE_PASSWORD}
  cors:                  # optional, off by default; exact origins scheme://host[:port] only, no * or paths
    allowed_origins: [https://console.example.com]

session:
  idle_timeout: 30m      # archive after this much inactivity
agent:
  deadline: 60s          # total time limit for one agent call
  tool_timeout: 30s      # timeout for one tool call
```

## Profile

One Profile is one agent, stored at `.kuul/profiles/<name>.yaml`:

```yaml
name: ops-assistant
identity:
  agent_name: Ops Assistant
  prompt_file: SOUL.md
provider:
  name: deepseek
  temperature: 0.2
tools: [read_file, http_get, shell, save_memory, recall_memory, github.*]
skills: [daily-pr-digest]
policy:
  file:
    allowed_paths: [./workspace]
  shell:
    allowed_commands: ["kubectl get", "git status"]
bootstrap: [AGENTS.md, SOUL.md, USER.md]
settings:
  max_iterations: 10
  max_history_turns: 20
```

| Field | Content |
|---|---|
| `name` | Profile name, i.e. the agent name |
| `identity` | Name, description, persona prompt (or a reference to `SOUL.md`) |
| `provider` | Provider name, model, parameters; `fallback` is reserved |
| `tools` | Available tools — the grant list. Supports `github.*`; high-risk tools must be listed individually |
| `skills` | Skills to use |
| `policy` | Resource allowlists; can only narrow `sandbox` in `kuul.yaml` |
| `channels` | Bound channels (`cli` / `rest`); only `cli` when omitted |
| `bootstrap` | Bootstrap files to inject |
| `settings` | Overrides for `max_iterations` and `max_history_turns` |

Profiles are validated against a JSON Schema at load time, and referenced providers, tools and bootstrap files must exist. Invalid configuration is reported with its field path; a Profile that fails validation doesn't block startup, but it isn't registered.

## mcp_servers.yaml

```yaml
github:
  transport: stdio
  command: npx
  args: [-y, "@modelcontextprotocol/server-github"]
  env:
    GITHUB_TOKEN: ${GITHUB_TOKEN}
  protocol: auto         # auto (default; falls back to the older protocol) | 2026-07-28 | 2025-11-25
  risk:                  # MCP tools are HIGH risk by default; mark LOW here if the server doesn't declare read-only
    list_pull_requests: LOW
crm:
  transport: http
  url: https://crm.internal/mcp
  headers:
    Authorization: "Bearer ${CRM_TOKEN}"
```

## Environment variables

| Variable | Purpose |
|---|---|
| `KUUL_API_KEYS` | Keys for the REST API |
| `DEEPSEEK_API_KEY`, `MOONSHOT_API_KEY`, … | Model secrets referenced as `${...}` in config |

## Defaults

| Item | Default |
|---|---|
| `max_iterations` | 10 |
| `max_history_turns` | 20 |
| Agent call timeout | 60 seconds |
| `session.idle_timeout` | 30 minutes |
| Max message size | 32 KB |
| Shell output limit | 64 KB |
| HTTP port | 8080 |
