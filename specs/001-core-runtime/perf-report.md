# 压测报告：kuul 核心阶段（US-5）

**Spec**：SC-002、SC-003 · **澄清 Q2**：必须压测并出报告；未达标项记为已知问题，不阻塞发布 · **日期**：2026-12-04

## 环境与方法

- 机器：Apple M4 Max（arm64，16 核，64 GB），JDK 21.0.8，单进程 `kuul serve`（HTTP，未开 TLS），SQLite WAL。
- 模型：本地替身，每次调用固定耗时 50 ms（OpenAI 兼容接口），不含网络抖动。
- 工具：`kuul-boot/src/test/java/io/kuul/perf/LoadTestMain.java`（JDK `HttpClient` + 虚拟线程），先预热 50 轮。
- 复现：

  ```bash
  ./mvnw -pl kuul-boot test-compile dependency:build-classpath -Dmdep.outputFile=cp.txt -Dmdep.includeScope=test
  java -cp "kuul-boot/target/test-classes:kuul-boot/target/classes:$(cat cp.txt)" \
       io.kuul.perf.LoadTestMain --soak-minutes 240 --report perf.md
  ```

## 结果

| 场景 | P50 | P99 | 最大 | 目标 | 结论 |
|---|---|---|---|---|---|
| 创建会话（500 次，顺序） | 3 ms | 25 ms | 74 ms | P99 < 200 ms | ✅ 达标 |
| 内部转发开销（200 条消息，端到端 − 50 ms 模型耗时） | 23 ms | 284 ms | 454 ms | 每次 < 50 ms | ❌ 中位数达标，尾部不达标 |
| 100 个并发会话 × 5 条消息，10 个 Profile | 429 ms | 715 ms | 722 ms | 无错误 | ✅ 0 错误（耗时见已知问题 2） |
| 稳定运行：10 个 Profile 持续 5 分钟 | — | — | — | 10 个 Agent 4 小时无崩溃 | ⚠️ 5 分钟 22,107 条消息、0 错误；4 小时未在本次执行 |

## 已知问题（转入扩展阶段，不阻塞发布）

1. **内部开销尾部偏高**：顺序请求 P99 284 ms，超过"每次 < 50 ms"。最可能的主因（US-5 审查指出）：`SQLiteDataSource` 不带连接池，
   每条语句都新开连接并重跑 WAL / busy_timeout 等 pragma；会话追加每次读出并重写整段 `messages_json`，单条消息开销随历史长度增长。
   方向：写线程持有一条长连接、读用小连接池；消息改为单独的表或增量追加；审计写入批量化。
2. **并发下排队明显**：100 个并发会话时单条消息 P50 429 ms（模型 50 ms）。所有写入经过单线程写执行器（research R4 的取舍：避免 SQLite 锁冲突），
   并发越高排队越长。0 错误、0 丢失，但延迟随并发线性增长。方向同上，另可考虑按会话分批提交。
3. **4 小时稳定运行未执行**：本次只跑了 5 分钟（0 错误）。发布前按上面的命令跑 `--soak-minutes 240` 补齐，并把结果追加到本报告。

## 结论

会话创建与正确性（并发 0 错误、0 丢失、重启后会话完整）达标；内部开销中位数达标但尾部未达标，并发吞吐受单写线程限制。
按澄清 Q2，以上作为已知问题记录，不阻塞核心阶段发布。
