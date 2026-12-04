# Quick Start

## Prerequisites

- **JDK 21+** (25 LTS recommended). kuul relies on virtual threads.
- No separate Maven install: the repository ships with the Maven Wrapper (`./mvnw`).
- An API key for at least one LLM provider (DeepSeek, Kimi, …), or a local Ollama / vLLM.

## Build <Badge type="tip" text="available" />

```bash
git clone https://github.com/likun758/kuul.git
cd kuul
./mvnw package
```

The result is `kuul-boot/target/kuul.jar`. Check it:

```bash
java -jar kuul-boot/target/kuul.jar --version
# kuul 0.1.0-SNAPSHOT
```

The CLI's light commands can also run on their own, without Spring:

```bash
java -jar kuul-cli/target/kuul-cli-0.1.0-SNAPSHOT-exec.jar --version
```

Below, `java -jar kuul.jar` is shortened to `kuul`.

## Initialize a workspace <Badge type="tip" text="available" />

```bash
kuul init
```

Creates the `.kuul/` workspace in the current directory: the three bootstrap files (`SOUL.md`, `AGENTS.md`, `USER.md`), `kuul.yaml` and `mcp_servers.yaml` templates, and a ready-to-use default Profile. Existing files are never overwritten; running it again reports "exists, skipped". Use `--workspace <dir>` to pick another directory.

## Configure a model <Badge type="tip" text="available" />

Declare a provider in `.kuul/kuul.yaml`; secrets come only from environment variables:

```yaml
providers:
  deepseek:
    type: openai-compatible
    base_url: https://api.deepseek.com
    api_key: ${DEEPSEEK_API_KEY}
    model: deepseek-chat
```

```bash
export DEEPSEEK_API_KEY=sk-...
```

::: danger Never put plain-text secrets in config
kuul refuses to load a Profile or `kuul.yaml` that contains a plain-text secret.
:::

## Chat <Badge type="tip" text="available" />

```bash
kuul chat                        # interactive; /quit to exit
kuul chat --message "Hello"      # single message: print the reply and exit
kuul chat --profile ops          # use profiles/ops.yaml
```

The default Profile grants two tools, `http_get` and `write_file`. They can only reach the domains in the `kuul.yaml` sandbox whitelist and only write under `./workspace` (relative paths are resolved against the directory that contains `.kuul/`). For example:

```bash
kuul chat --message "Check today's weather in Beijing (https://wttr.in/Beijing?format=3) and save it as a report in workspace/reports/today.md"
```

Every model call and tool call is appended to `.kuul/logs/audit/audit-<UTC date>.jsonl`; all records of one turn share a `trace_id`.

## Start the HTTP server <Badge type="tip" text="available" />

```bash
export KUUL_API_KEYS=your-api-key
kuul serve                       # port from server.port in kuul.yaml, 8080 by default
```

```bash
curl -X POST http://localhost:8080/api/v1/agents/default/invoke \
  -H "Authorization: Bearer your-api-key" \
  -H "Content-Type: application/json" \
  -d '{"message": "What is the weather in Shanghai today?"}'
```

Response:

```json
{ "content": "…", "iterations": 2, "stopReason": "FINAL_ANSWER", "traceId": "…",
  "toolCalls": [ { "name": "http_get", "status": "completed" } ] }
```

`/agents/{name}/invoke` creates a session for each call and archives it right after; for multi-turn conversations use `POST /sessions` and `POST /sessions/{id}/messages`, see [REST API](./api). For HTTPS, configure a certificate under `server.tls` in `kuul.yaml`, see [Configuration](./configuration).

Check the instance with `kuul status`, and recent audit records with `kuul audit tail`.

## 1.0 acceptance demos

Before 1.0 is released, these five demos must pass:

| Demo | What it verifies |
|---|---|
| 1 | An agent calls a weather API, then writes a daily report with the file tool (LLM + ReAct + built-in tools) |
| 2 | A preference stated in one conversation is used in the next — even after a restart (Memory) |
| 3 | A cross-tool task via SKILL.md + an external MCP server (plugin tools) |
| 4 | An external system does "create session → send message → archive" over REST (Web Service) |
| 5 | Unauthorized tool calls and invalid API keys are rejected and visible in the audit log (governance baseline) |
