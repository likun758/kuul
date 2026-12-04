# Quickstart: 验证 kuul 核心阶段

**Feature**: [spec.md](spec.md) · 本文是**验证指南**：每个 Story 结束时按对应小节跑一遍，证明功能端到端可用。
接口细节见 [contracts/](contracts/)，数据见 [data-model.md](data-model.md)。

## 前置条件

```bash
export JAVA_HOME=~/Tools/Language/JVM/jdk-21.0.8.jdk/Contents/Home
./mvnw package                 # 编译、全部测试、打包 → kuul-boot/target/kuul.jar
scripts/verify.sh              # 宪章守卫 + Maven verify + 站点构建
alias kuul="java -jar $PWD/kuul-boot/target/kuul.jar"   # 绝对路径：下文会 cd 到别的目录
```

真实模型冒烟测试单独执行，不进 CI，需要 `DEEPSEEK_API_KEY` 和 `MOONSHOT_API_KEY`。打 tag `us-1` 前两个都必须通过；未设置时测试显示"已跳过"，不能写成通过。

## US-1：对接 LLM（契约测试 + Demo 0）

```bash
./mvnw -pl kuul-provider -am test                     # WireMock 契约测试
./mvnw -pl kuul-boot -am test -Dtest=Demo0ProviderE2ETest -Dsurefire.failIfNoSpecifiedTests=false   # Demo 0：按名称对接模型
./mvnw -pl kuul-provider -am verify -Psmoke           # 真实 Key 冒烟（两个 Key 都要设置，两个都要通过）
```

预期：契约测试覆盖文本响应、`tool_calls` 解析（且无 Tool 被执行）、Token 用量、Provider 错误 → `ProviderException`、
缺失 / 明文密钥的配置错误信息含文件 + 字段路径 + 变量名。

## US-2：Demo 1 —— 查天气写日报

```bash
mkdir /tmp/kuul-demo && cd /tmp/kuul-demo
kuul init                                              # 再执行一次，应提示"已存在，跳过"
export DEEPSEEK_API_KEY=…
kuul chat --message "查今天北京天气，写成日报保存到 workspace/reports/today.md"
cat workspace/reports/today.md                         # 含天气信息
grep -c '"action":"llm_call"\|"action":"tool_call"' .kuul/logs/audit/audit-$(date -u +%F).jsonl   # ≥ 3（审计按 UTC 日期分文件）
```

负面：把 Profile 的 `tools` 去掉 `write_file` 再跑一次 → 回复说明无法写文件，文件未生成，审计中没有 `write_file` 的 `tool_call`。未授权的 Tool 不会出现在发给模型的 Tool 列表里，所以真实模型通常不会再尝试；若仍调用，会被拒绝并记一条 `policy_denied`（E2E 测试用脚本化模型覆盖）。
自动化：`kuul-boot` 中 `Demo1WeatherReportE2ETest`（WireMock 模拟天气 API 与模型）。

## US-3：Demo 2 —— 跨重启记住偏好

```bash
kuul chat --message "记住：以后日报都用英文写"
cat .kuul/memory/default/$(whoami)/MEMORY.md           # 新增带日期标题的条目
# 进程已退出 = 重启
kuul chat --message "写今天的日报"                       # 回复为英文
```

隔离：以另一用户（或另一 Profile）对话，看不到该偏好。自动化：`Demo2MemoryAcrossRestartE2ETest`。

## US-4：Demo 3 —— SKILL.md + MCP 零代码

1. 在 `.kuul/mcp_servers.yaml` 配置测试 MCP Server（仓库自带的 stdio 测试 Server）；
2. 放入 `.kuul/skills/pr-digest/SKILL.md`；
3. Profile 加上 `skills: [pr-digest]`、`tools: [testsrv.*, testsrv.post_message]`（`list_pull_requests` 声明了只读，可由通配符授权；`post_message` 默认高风险，需逐个授权）；
4. `kuul chat --message "按 pr-digest 整理今天的 PR 并发到频道"` → 依次调用 `testsrv.list_pull_requests`、`testsrv.post_message`。

负面用例（全部必须被拒绝并审计）：`read_file ../../etc/passwd`、指向外部的符号链接、`shell "ls; rm -rf /"`、`ls | sh`、`ls $(whoami)`、
`http_get` 被 302 到非白名单域名、Profile 写 `tools: ["*"]` 期望拿到 `shell`。自动化：`Demo3SkillMcpE2ETest`、`SandboxBypassTest`。

## US-5：Demo 4 / Demo 5 —— REST 与治理

```bash
export KUUL_API_KEYS=dev-key-123
kuul serve &
H='Authorization: Bearer dev-key-123'
S=$(curl -s -H "$H" -H 'Content-Type: application/json' -d '{"profile":"default","userId":"alice"}' localhost:8080/api/v1/sessions | jq -r .sessionId)
curl -s -H "$H" -H 'Content-Type: application/json' -d '{"message":"你好"}' localhost:8080/api/v1/sessions/$S/messages
curl -s -H "$H" localhost:8080/api/v1/sessions/$S | jq '.messages | length'
curl -s -X DELETE -H "$H" localhost:8080/api/v1/sessions/$S | jq .status            # "archived"
# Demo 5
for p in info profiles tools "memory?profile=default&userId=alice"; do curl -s -H "$H" "localhost:8080/api/v1/$p"; done
curl -s -o /dev/null -w '%{http_code}\n' -H 'Authorization: Bearer wrong' localhost:8080/api/v1/info   # 401
curl -s -o /dev/null -w '%{http_code}\n' localhost:8080/api/v1/health                                  # 200
kuul audit tail -n 20                                  # 能看到 api_access 的 ok 与 unauthorized；policy_denied 只在有 Tool 被拒时出现（见 US-2 负面用例）
sqlite3 .kuul/data/kuul.db 'select count(*) from llm_calls; select status,count(*) from tool_invocations group by 1;'
```

重启恢复：停服务 → 再 `kuul serve` → `GET /sessions/$S` 历史完整。HTTPS：证书放 `.kuul/certs/`（TLS 路径相对 `.kuul/`），在 `kuul.yaml` 打开 `server.tls` 后用 `curl --cacert .kuul/certs/server.crt https://localhost:8080/...` 访问；同一端口的明文 HTTP 返回 400。
自动化：`Demo4RestSessionE2ETest`、`Demo5GovernanceE2ETest`。压测：`LoadTestMain` → `perf-report.md`（未达标不阻塞，见 spec 澄清 Q2）。

## Docker（FR-047）

```bash
./mvnw package && docker build -t kuul .
docker volume create kuul-data
docker run --rm -v kuul-data:/srv/kuul kuul init
docker run -d --name kuul -p 127.0.0.1:8080:8080 -v kuul-data:/srv/kuul -e DEEPSEEK_API_KEY -e KUUL_API_KEYS kuul
curl -s localhost:8080/api/v1/health                   # UP
docker exec kuul id                                    # uid=…(kuul)，非 root
docker rm -f kuul && docker volume rm kuul-data        # 清理
```

## 收口检查

- `scripts/verify.sh` 全部 PASS；`kuul-reviewer` 结论 PASS；
- 5 个 E2E 测试通过；新手按本文 30 分钟内跑通 US-2 与 US-5 两节（SC-007）。
