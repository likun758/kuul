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

`/agents/{name}/invoke` creates a session for each call and archives it right after; for multi-turn conversations use `POST /sessions` and `POST /sessions/{id}/messages`, see [REST API](./api). Before serving others, [enable HTTPS](#enable-https).

Check the instance with `kuul status`, and recent audit records with `kuul audit tail`.

## Enable HTTPS <Badge type="tip" text="available" />

::: warning API keys can be sniffed over plain HTTP
Plain HTTP is fine for trying kuul on your own machine. When you serve others, either turn on the built-in TLS or put kuul behind a reverse proxy that terminates TLS.
:::

**Built-in TLS**: put the certificate and private key in `.kuul/certs/` and enable it in `kuul.yaml`:

```yaml
server:
  port: 8443
  tls:
    enabled: true
    cert: ./certs/server.crt     # relative paths resolve against .kuul/
    key: ./certs/server.key
    # or PKCS12 / JKS: keystore: ./certs/kuul.p12 + keystore_password: ${KUUL_TLS_KEYSTORE_PASSWORD}
```

The port then accepts HTTPS only; plain requests get 400. A missing certificate file or password stops startup and names the field. To check with a self-signed certificate:

```bash
curl --cacert .kuul/certs/server.crt https://localhost:8443/api/v1/health
```

**Reverse proxy**: kuul stays on HTTP and Nginx terminates TLS. Open only 443 in the firewall, never kuul's own port.

```nginx
server {
    listen 443 ssl;
    server_name kuul.example.com;
    ssl_certificate     /etc/nginx/certs/kuul.crt;
    ssl_certificate_key /etc/nginx/certs/kuul.key;

    location /api/ {
        proxy_pass http://127.0.0.1:8080;
        proxy_set_header Host $host;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto https;
        proxy_read_timeout 90s;   # an agent call runs at most 60 seconds
    }
}
```

## Docker <Badge type="tip" text="available" />

The `Dockerfile` at the repository root puts the same `kuul.jar` into a JRE 21 image:

```bash
./mvnw package                                   # builds kuul-boot/target/kuul.jar first
docker build -t kuul .
docker volume create kuul-data
docker run --rm -v kuul-data:/srv/kuul kuul init

export DEEPSEEK_API_KEY=sk-... KUUL_API_KEYS=your-api-key
docker run -d --name kuul -p 127.0.0.1:8080:8080 -v kuul-data:/srv/kuul \
  -e DEEPSEEK_API_KEY -e KUUL_API_KEYS kuul       # the default command is serve
```

- The `.kuul/` workspace (config, Profiles, memory, SQLite, audit log) lives in the `/srv/kuul` volume and survives a new container;
- the port is published on localhost only (`127.0.0.1`): Docker's published ports bypass host firewalls such as ufw. To serve others, put a reverse proxy in front, or enable the built-in TLS (certificates in the volume under `/srv/kuul/.kuul/certs/`, configured as in the previous section) before publishing it beyond localhost;
- the container runs as the non-root user `kuul`, so use a named volume: a bind-mounted host directory must be writable by the container's `kuul` user;
- secrets come only from environment variables and are never baked into the image; `-e NAME` without a value takes it from your shell;
- every other command works too, e.g. `docker run --rm -v kuul-data:/srv/kuul -e DEEPSEEK_API_KEY kuul chat --message "hello"`.

## 1.0 acceptance demos

Before 1.0 is released, these five demos must pass:

| Demo | What it verifies |
|---|---|
| 1 | An agent calls a weather API, then writes a daily report with the file tool (LLM + ReAct + built-in tools) |
| 2 | A preference stated in one conversation is used in the next — even after a restart (Memory) |
| 3 | A cross-tool task via SKILL.md + an external MCP server (plugin tools) |
| 4 | An external system does "create session → send message → archive" over REST (Web Service) |
| 5 | Unauthorized tool calls and invalid API keys are rejected and visible in the audit log (governance baseline) |
