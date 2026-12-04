# Contract: REST API（`/api/v1`）

**Spec**: FR-034 ~ FR-040a · **Story**: US-5

## 通用约定

- 前缀 `/api/v1`；请求 / 响应均为 `application/json; charset=utf-8`。
- 鉴权：`Authorization: Bearer <key>`。Key 来自环境变量 `KUUL_API_KEYS`（逗号分隔），常量时间比较（`MessageDigest.isEqual`）。
  除 `GET /api/v1/health` 外全部要求鉴权。失败 → 401。
- 每个请求（`/health` 除外）在响应后写一条 `api_access` 审计：鉴权失败 `outcome=unauthorized`，2xx `outcome=ok`，4xx / 5xx `outcome=error`；摘要含方法、路径、状态码。
- 每个请求生成 `trace_id`，放入 MDC，并通过响应头 `X-Trace-Id` 返回。
- 同步返回；单次 Agent 调用最长 60 秒。
- CORS 默认关闭；`server.cors.allowed_origins` 配置后只对列出的来源开放（见 [config-schemas.md](config-schemas.md)）。预检 `OPTIONS` 在鉴权之前应答、不审计；来源不在列表中返回 403；允许方法 GET / POST / DELETE，允许请求头 `Authorization`、`Content-Type`、`X-Trace-Id`，暴露 `X-Trace-Id`，不允许携带凭据（Cookie）。
- HTTPS：`kuul.yaml` 中 `server.tls.enabled=true` 时只监听 HTTPS（见 [config-schemas.md](config-schemas.md)）。

### 错误响应

```json
{ "code": "SESSION_BUSY", "message": "session 3f… is processing another message", "traceId": "…", "timestamp": "2026-12-01T08:00:00Z" }
```

| HTTP | `code` 示例 | 场景 |
|---|---|---|
| 400 | `INVALID_REQUEST`、`MESSAGE_TOO_LARGE`、`INVALID_USER_ID` | 参数错误、消息 > 32KB、用户 ID 不合法 |
| 401 | `UNAUTHORIZED` | 缺失 / 无效 API Key |
| 404 | `PROFILE_NOT_FOUND`、`SESSION_NOT_FOUND`、`SESSION_ARCHIVED` | |
| 409 | `SESSION_BUSY` | 同一会话并发 |
| 500 | `INTERNAL_ERROR` | 未预期错误（不泄露堆栈） |
| 503 | `PROVIDER_UNAVAILABLE`、`UNHEALTHY` | Provider 故障；健康检查失败 |
| 504 | `DEADLINE_EXCEEDED` | 超过 60 秒 |

`userId` 规则（澄清 Q1 / Q4）：可选；`^[A-Za-z0-9._@-]{1,64}$` 且不为 `.` / `..`；缺省时为 API Key 标识。

## 端点（10 个，6 个 Controller）

### SessionController

**POST /sessions** → 201（每次新建；同一用户可同时有多个活跃 REST 会话）

```json
// request
{ "profile": "default", "userId": "alice" }
// response
{ "sessionId": "uuid", "profile": "default", "userId": "alice", "status": "active", "createdAt": "…" }
```

**POST /sessions/{id}/messages** → 200

```json
// request
{ "message": "查今天北京天气并写成日报" }
// response = AgentResponse
{ "content": "…", "iterations": 3, "stopReason": "FINAL_ANSWER", "traceId": "…",
  "toolCalls": [ { "name": "http_get", "status": "completed" }, { "name": "write_file", "status": "completed" } ] }
```

**GET /sessions/{id}** → 200：`{ sessionId, profile, userId, status, createdAt, lastActiveAt, archivedAt, messages: [ 最近 ≤100 条 Message ] }`

**DELETE /sessions/{id}** → 200：归档（不物理删除），返回 `{ sessionId, status: "archived", archivedAt }`。重复删除幂等。

### AgentController

**POST /agents/{name}/invoke** → 200：`{ "message": "…", "userId": "alice" }` → `AgentResponse`。每次新建一个会话并在完成后立即归档。

### ProfileController

**GET /profiles** → `[ { name, description, provider, tools, skills } ]`（只列已成功加载的 Profile）。

### MemoryController

**GET /memory?profile=default&userId=alice** → `{ profile, userId, content }`（`MEMORY.md` 原文；不存在时 `content=""`）。

### ToolController

**GET /tools[?profile=default]** → `[ { name, description, risk, source } ]`；带 `profile` 时返回该 Profile 授权后的交集。

### SystemController

**GET /health**（免鉴权）→ 200 `{ status: "UP", checks: { database: "UP", providers: { deepseek: "UP" } } }`；任一 DOWN → 503。结果缓存 30 秒。

**GET /info** → `{ version, profilesLoaded, mcpServers: { github: "CONNECTED", crm: "RECONNECTING" } }`。
