# 快速开始

## 前置条件

- **JDK 21+**（推荐 25 LTS）。kuul 使用虚拟线程。
- 不需要单独安装 Maven：仓库自带 Maven Wrapper（`./mvnw`）。
- 至少一个 LLM Provider 的 API Key（DeepSeek、Kimi 等），或本地的 Ollama / vLLM。

## 构建 <Badge type="tip" text="可用" />

```bash
git clone https://github.com/likun758/kuul.git
cd kuul
./mvnw package
```

产物是 `kuul-boot/target/kuul.jar`。验证一下：

```bash
java -jar kuul-boot/target/kuul.jar --version
# kuul 0.1.0-SNAPSHOT
```

CLI 的轻命令也可以单独运行，不启动 Spring：

```bash
java -jar kuul-cli/target/kuul-cli-0.1.0-SNAPSHOT-exec.jar --version
```

下文把 `java -jar kuul.jar` 简写为 `kuul`。

## 初始化工作区 <Badge type="tip" text="可用" />

```bash
kuul init
```

在当前目录生成 `.kuul/` 工作区：三个 Bootstrap 文件（`SOUL.md`、`AGENTS.md`、`USER.md`）、`kuul.yaml` 和 `mcp_servers.yaml` 模板、一份开箱即用的默认 Profile。已存在的文件不会被覆盖，再次执行会提示"已存在，跳过"。用 `--workspace <dir>` 可以指定别的目录。

## 配置模型 <Badge type="tip" text="可用" />

在 `.kuul/kuul.yaml` 中声明 Provider，密钥只通过环境变量注入：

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

::: danger 不要把明文密钥写进配置
Profile 和 `kuul.yaml` 中出现明文密钥时，kuul 会直接拒绝加载。
:::

## 对话 <Badge type="tip" text="可用" />

```bash
kuul chat                     # 交互对话，/quit 退出
kuul chat --message "你好"    # 单条消息，输出回复后退出
kuul chat --profile ops       # 使用 profiles/ops.yaml
```

默认 Profile 授权了 `http_get` 和 `write_file` 两个 Tool，只能访问 `kuul.yaml` 沙箱白名单里的域名，只能写 `./workspace` 下的文件（相对路径以 `.kuul/` 所在目录为基准）。例如：

```bash
kuul chat --message "查今天北京天气（可用 https://wttr.in/Beijing?format=3），写成日报保存到 workspace/reports/today.md"
```

每次模型调用和 Tool 调用都会追加到 `.kuul/logs/audit/audit-<UTC 日期>.jsonl`，同一轮对话共用一个 `trace_id`。

## 启动 HTTP 服务 <Badge type="tip" text="可用" />

```bash
export KUUL_API_KEYS=your-api-key
kuul serve                    # 端口取 kuul.yaml 的 server.port，默认 8080
```

```bash
curl -X POST http://localhost:8080/api/v1/agents/default/invoke \
  -H "Authorization: Bearer your-api-key" \
  -H "Content-Type: application/json" \
  -d '{"message": "今天上海天气怎么样？"}'
```

返回：

```json
{ "content": "…", "iterations": 2, "stopReason": "FINAL_ANSWER", "traceId": "…",
  "toolCalls": [ { "name": "http_get", "status": "completed" } ] }
```

`/agents/{name}/invoke` 每次新建会话、用完即归档；多轮对话用 `POST /sessions` 和 `POST /sessions/{id}/messages`，见 [REST API](./api)。对外提供服务前请先[开启 HTTPS](#开启-https)。

运行情况可以用 `kuul status` 查看，最近的审计记录用 `kuul audit tail`。

## 开启 HTTPS <Badge type="tip" text="可用" />

::: warning 明文 HTTP 下 API Key 可被窃听
只在本机试用时可以用 HTTP；对外提供服务时，开启内置 TLS 或放在终止 TLS 的反向代理之后，二选一。
:::

**内置 TLS**：把证书和私钥放到 `.kuul/certs/`，在 `kuul.yaml` 中开启：

```yaml
server:
  port: 8443
  tls:
    enabled: true
    cert: ./certs/server.crt     # 相对路径以 .kuul/ 为基准
    key: ./certs/server.key
    # 或者 PKCS12 / JKS：keystore: ./certs/kuul.p12 + keystore_password: ${KUUL_TLS_KEYSTORE_PASSWORD}
```

开启后该端口只接受 HTTPS，明文请求返回 400；证书文件不存在或口令缺失时启动失败，并报出字段路径。用自签名证书验证：

```bash
curl --cacert .kuul/certs/server.crt https://localhost:8443/api/v1/health
```

**反向代理**：kuul 保持 HTTP，由 Nginx 终止 TLS；防火墙只放行 443，不要对外开放 kuul 的端口。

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
        proxy_read_timeout 90s;   # Agent 调用最长 60 秒
    }
}
```

## Docker <Badge type="tip" text="可用" />

仓库根目录的 `Dockerfile` 把同一个 `kuul.jar` 装进 JRE 21 镜像：

```bash
./mvnw package                                   # 先构建 kuul-boot/target/kuul.jar
docker build -t kuul .
docker volume create kuul-data
docker run --rm -v kuul-data:/srv/kuul kuul init

export DEEPSEEK_API_KEY=sk-... KUUL_API_KEYS=your-api-key
docker run -d --name kuul -p 127.0.0.1:8080:8080 -v kuul-data:/srv/kuul \
  -e DEEPSEEK_API_KEY -e KUUL_API_KEYS kuul       # 默认命令是 serve
```

- 工作区 `.kuul/`（配置、Profile、记忆、SQLite、审计日志）在卷 `/srv/kuul` 里，重建容器不会丢；
- 端口只发布在本机（`127.0.0.1`）：Docker 发布的端口会绕过 ufw 等主机防火墙，对外服务时让反向代理转发到这里，或者开启内置 TLS（证书放在卷里的 `/srv/kuul/.kuul/certs/`，配置方式见上一节）后再发布到外网；
- 容器以非 root 用户 `kuul` 运行，请用命名卷：挂载宿主机目录时需要该目录允许容器内的 `kuul` 用户写入；
- 密钥只通过环境变量传入，不写进镜像。`-e NAME` 不带值时取当前 shell 里的值；
- 其他命令同样可用，例如 `docker run --rm -v kuul-data:/srv/kuul -e DEEPSEEK_API_KEY kuul chat --message "你好"`。

## 1.0 的验收 Demo

1.0 发布前，以下 5 个 Demo 必须跑通：

| Demo | 验证内容 |
|---|---|
| 1 | Agent 调天气 API，再用文件 Tool 写日报（LLM + ReAct + 内置 Tool） |
| 2 | 第一次对话告知偏好，第二次对话（可在重启后）能引用（Memory） |
| 3 | 通过 SKILL.md + 外部 MCP Server 完成跨工具任务（Plugin Tool） |
| 4 | 外部系统通过 REST 完成“创建会话 → 发消息 → 归档”（Web Service） |
| 5 | 未授权的 Tool 调用和无效 API Key 都被拒绝，并能在审计日志中查到（治理基线） |
