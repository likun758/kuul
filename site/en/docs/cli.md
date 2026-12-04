# CLI

kuul's CLI is built on Picocli and its entry point is `kuul.jar`. Below, `java -jar kuul.jar` is shortened to `kuul`.

## Commands <Badge type="tip" text="available" />

| Command | Description | Kind |
|---|---|---|
| `--version` / `--help` | Print the version / help; with no arguments, print version and usage | Light |
| `init` | Initialize the `.kuul/` workspace and its database without overwriting existing files | Light |
| `profile list \| create \| show \| delete` | Manage Profiles; `list` also shows whether each one is valid, `delete` needs `--yes` | Light |
| `session list` | List sessions, newest first; `--status active\|archived`, `--limit` (default 50) | Light |
| `audit tail` | Show recent audit entries; `-n` (default 20), `-f` keeps following | Light |
| `chat` | Interactive chat; `--message` sends a single message, `--profile` picks a Profile; `/quit` exits | Heavy |
| `serve` | Start the HTTP server on `server.port` from `kuul.yaml` (default 8080); `--port` overrides it | Heavy |
| `gateway` | Long-running daemon; same as `serve` in 1.0, hosts IM channels later | Heavy |
| `status` | Status of the workspace, Profiles, providers, MCP servers and database | Heavy |
| `provider list` | List providers and their connectivity | Heavy |
| `tool list` | List registered tools with risk and source (incl. MCP); `--profile` shows only what that Profile grants | Heavy |

The global option `--workspace <dir>` selects the workspace (default: `.kuul/` in the current directory); it can go before or after the subcommand.

The CLI can also run on its own without Spring (light commands only; heavy commands say they need `kuul.jar`):

```bash
java -jar kuul-cli/target/kuul-cli-0.1.0-SNAPSHOT-exec.jar --version
```

## Light vs. heavy commands

- **Light commands** don't start Spring; they read and write files or use JDBC directly and finish in under a second;
- **Heavy commands** start the Spring context and initialize providers and MCP connections; a long-running server starts in 2–4 seconds.

The three run modes (`chat`, `serve`, `gateway`) differ only in the access layer; they share the same Profiles, engine and storage.

## Examples

```bash
kuul init
kuul profile create sales-insight
kuul chat --profile sales-insight
kuul chat --message "Summarize yesterday's alerts"
kuul serve --port 9090
kuul session list --status active
kuul audit tail -n 50
```
